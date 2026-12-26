"""Generate a C11 interface and its Rust exports from the Android scheduling schema.

Only the current typed API is exported. Old page operations and Android-specific
gallery frames remain available through the versioned compatibility interface.
"""
from subprocess import run

TYPES = {
    "int": ("int32_t", "i32"),
    "long": ("int64_t", "i64"),
    "flag": ("uint8_t", "u8"),
    "size": ("size_t", "usize"),
    "data": ("const uint8_t *", "*const u8"),
    "array": ("const RavenFileUnit *", "*const RavenFileUnit"),
    "text": ("RavenText",) * 2,
    "text?": ("RavenText",) * 2,
    "int?": ("RavenOptionalInt",) * 2,
    "long?": ("RavenOptionalLong",) * 2,
    "epochs": ("RavenEpochs",) * 2,
    "units": ("RavenFileUnits",) * 2,
}
INPUTS = {
    "RavenText": "data:data len:size",
    "RavenOptionalInt": "present:flag value:int",
    "RavenOptionalLong": "present:flag value:long",
    "RavenEpochs": "intent:long session:long route:long",
    "RavenFileUnit": "name:text expected:long",
    "RavenFileUnits": "data:array len:size",
}


def fields(spec):
    return dict(item.split(":") for item in spec.split())


def convert(name, kind):
    if kind == "flag":
        return f"flag({name})?"
    if kind == "epochs":
        return f"api::Epochs{{ intent:{name}.intent, session:{name}.session, route:{name}.route }}"
    if kind == "text":
        return f"text({name}, 1 << 20)?"
    if kind == "text?":
        return f"optional_text({name})?"
    if kind == "units":
        return f"file_units({name})?"
    if kind.endswith("?"):
        return f"flag({name}.present)?.then_some({name}.value)"
    return name


def c_scheduling(root, schema, banner):
    header = banner + """#ifndef RAVEN_SCHEDULING_H
#define RAVEN_SCHEDULING_H
#include <stddef.h>
#include <stdint.h>
#ifdef __cplusplus
extern "C" {
#endif

/* Status codes match raven_core.h. Only read *out on success. All inputs
 * are borrowed for the call. Text is UTF-8 without a terminator. NULL,0
 * denotes absent optional text. Flags and presence bits must be 0 or 1.
 * Enter with queue id 0 to create it. Leave each ticket once. Polling
 * (acquire/ready/release) and events (reserve/return) use separate queues.
 * A returned ticket of 0 means no waiter needs waking.
 * Pass current epochs to accept_scoped. If continuing, use the returned
 * ticket and page for the next request with the supplied next cursor.
 * cursor_retained reports whether the core retained its text. Always close
 * the window. subscription returns 1 to skip a check. */
"""
    rust = banner + "use super::*;\n"
    declared = set()

    def structure(name, members):
        nonlocal header, rust
        if name in declared:
            return
        declared.add(name)
        header += "typedef struct {\n"
        rust += f"#[repr(C)]\n#[derive(Clone, Copy)]\npub struct {name} {{\n"
        for field, kind in members.items():
            ctype, rtype = TYPES[kind]
            header += f"    {ctype} {field};\n"
            rust += f"    pub {field}: {rtype},\n"
        header += f"}} {name};\n"
        rust += "}\n"

    for name, spec in INPUTS.items():
        structure(name, fields(spec))
    for operation, (method, spec, result) in schema.items():
        op = operation[0] if isinstance(operation, tuple) else operation
        if op not in {853, 854, 855, 859, 860, 861, 864, 865, 868, 869, 870, 871, 872, 873}:
            continue
        sqlite = 870 <= op <= 873
        if op == 870:
            header += """
/* Define RAVEN_SQLITE when linking a build with the sqlite feature.
 * A start handle of 0 indicates saturation. Probe at most 128 units
 * (expected=-1 if unknown). Actions are fetch=0 invalid=1 refill=2
 * complete=3 queue=4. Save inside a write transaction before proceeding.
 * A false save means stop. Close every nonzero job, even on errors. */
"""
        if sqlite:
            header += "#ifdef RAVEN_SQLITE\n"
            rust += '#[cfg(feature="sqlite")]\n'
        args = fields(spec)
        ret, *parts = result.split()
        columns = fields(" ".join(parts))
        if columns:
            if "cursor" in columns:
                del columns["cursor"]
                columns["cursor_retained"] = "flag"
            ctype = rtype = "Raven" + ret
            structure(ctype, columns)
        else:
            ctype, rtype = TYPES[ret]
        symbol = "raven_schedule_" + method
        params = [f"{TYPES[k][0]} {n}" for n, k in args.items()] + [f"{ctype} *out"]
        header += f"int32_t {symbol}(" + ", ".join(params) + ");\n"
        if sqlite:
            header += "#endif\n"
        if sqlite and columns:
            rust += '#[cfg(feature="sqlite")]\n'
        params = [f"{n}: {TYPES[k][1]}" for n, k in args.items()] + [f"out: *mut {rtype}"]
        rust += f"""/// # Safety
/// Input spans must be readable for the call and out must be writable,
/// aligned and disjoint from inputs.
#[no_mangle]
pub unsafe extern "C" fn {symbol}({', '.join(params)}) -> i32 {{
    unsafe {{ output(out, || {{
"""
        values = {n: convert(n, k) for n, k in args.items()}
        if method == "accept_scoped":
            ticket = values.pop("ticket")
            members = ", ".join(n if n == v else f"{n}: {v}" for n, v in values.items())
            rust += f"let step = api::accept_page(api::PageResponse{{{members},previous:None}}, Some({ticket})).ok_or(RAVEN_EMPTY)?;\n"
            source = {n: "step." + n for n in columns}
            source["cursor_retained"] = "step.retained_cursor().is_some()"
        else:
            binding = "(" + ", ".join(columns) + ")" if columns else "value"
            rust += f"let {binding} = api::{method}({', '.join(values.values())}).ok_or(RAVEN_EMPTY)?;\n"
            source = {n: n for n in columns}
        if columns:
            rust += f"Ok({rtype}{{\n"
            for n, k in columns.items():
                v = source[n]
                if k == "flag":
                    v = f"u8::from({v})"
                rust += (n if n == v else f"{n}: {v}") + ",\n"
            rust += "})\n"
        else:
            rust += "Ok(u8::from(value))\n" if ret == "flag" else "Ok(value)\n"
        rust += "}) }\n}\n"
    header += """#ifdef __cplusplus
}
#endif
#endif
"""
    ffi = root / "crates/raven-ffi-c"
    yield ffi / "include/raven_scheduling.h", header
    formatted = run(["rustfmt", "--edition", "2021"], input=rust, text=True,
                    capture_output=True, check=True).stdout
    yield ffi / "src/scheduling/generated.rs", formatted
