"""Generate both sides of the typed LAN and scheduling bridge. Run with --check in CI."""
from pathlib import Path
from subprocess import run
from c_scheduling import c_scheduling
import argparse

ROOT = Path(__file__).resolve().parents[1]
KOTLIN = ROOT.parents[1] / "feature/settings/src/main/kotlin/com/raven/app/feature/settings/lansync"

# Legacy wire order. Each type carries its own bounds, wire codec and host type.
TYPES = {
    "port": ("Int", "int", "r.int()?.try_into().ok()?"),
    "size": ("Long", "long", "r.long()?.try_into().ok()?"),
    "count": ("Int", "int", "r.int()?.try_into().ok()?"),
    "int": ("Int", "int", "r.int()?"),
    "flag": ("Boolean", "flag", "crate::media::flag(&mut r)?"),
    "text": ("String", "text", "r.text()?"),
    "ip": ("String", "text", "r.text()?.parse().ok()?"),
    "beacon": ("ByteArray", "bytes", "r.bytes()?"),
    "targets": ("List<String>", "strings", "super::discovery::targets(&mut r)?"),
    "bytes": ("ByteArray", "bytes", "r.bytes()?"),
}

SCHEMA = {
    800: ("start", "port:port loopback:flag capacity:count handshake_ms:count", "binding"),
    801: ("stop", "id:int", "unit"),
    802: ("connect", "port:port host:ip loopback:flag", "handle"),
    803: ("poll_event", "id:int", "event"),
    804: ("send", "id:int kind:count payload:bytes", "unit"),
    805: ("receive", "id:int limit:count", "frame"),
    806: ("authenticated", "id:int timeout_ms:count", "unit"),
    807: ("bind_discovery", "loopback:flag beacon:beacon", "binding"),
    (808, 0): ("poll_discovery", "id:int", "peer"),
    (808, 1): ("announce", "id:int targets:targets", "unit"),
    (808, 2): ("probe", "id:int targets:targets", "unit"),
    809: ("stop_discovery", "id:int", "unit"),
    810: ("describe_media", "id:int path:text", "media"),
    811: ("send_media", "id:int path:text size:size sequence:int key:bytes client:text server:text", "handle"),
    812: ("receive_media", "id:int path:text size:size sequence:int key:bytes client:text server:text sha256:text tag:text", "handle"),
    814: ("send_snapshot", "id:int key:bytes client:text server:text sequence:int json:bytes", "unit"),
    815: ("receive_snapshot", "id:int key:bytes client:text server:text sequence:int", "frame"),
    816: ("begin_handshake", "id:int", "unit"),
    817: ("confirm_peer", "id:int client:bytes server:bytes", "proof"),
}

RESULTS = {
    "unit": ("Unit", "Unit", ""),
    "handle": ("Int", "int()", ".map(|id| put_int(&mut out, id))"),
    "binding": ("Binding", "Binding(int(), int())",
                ".map(|(id, port)| { put_int(&mut out,id); put_int(&mut out,port.into()); })"),
    "event": ("Event", "Event(int(), text())",
              ".map(|(id, ip)| { put_int(&mut out,id); put_text(&mut out,&ip.to_string()); })"),
    "proof": ("Proof", "Proof(status, if (status == 10) bytes() else null)",
              ".and_then(|error| { if let Some(bytes) = error { put_int(&mut out,bytes.len() as i32); out.extend(bytes); Err(super::Error::Interrupted) } else { Ok(()) } })"),
    "peer": ("Peer", "Peer(text(), text())", ""),
    "media": ("Media", "Media(long(), text())",
              ".map(|(size, sha256)| { out.extend(size.to_be_bytes()); put_text(&mut out,&sha256); })"),
    "frame": ("LanSyncFrameCodec.Frame", "LanSyncFrameCodec.Frame(int().toByte(), bytes())",
              ".map(|(kind, bytes)| { put_int(&mut out,kind.into()); put_int(&mut out,bytes.len() as i32); out.extend(bytes); })"),
}


def camel(name):
    first, *rest = name.split("_")
    return first + "".join(part.title() for part in rest)


# Admission, page windows and subscription decisions use the existing status-free wire format.
# A field is decoded before any state change. Frames with trailing bytes never reach business logic.
SCHEDULING = {
    853: ("acquire_file", "version:int", "FileTicket ticket:long admitted:flag"),
    854: ("file_ready", "ticket:long", "flag"),
    855: ("release_file", "ticket:long", "flag"),
    857: ("gallery", "frame:bytes event:text worker:int index:int now:long delay:long",
          "PageGrant frame:bytes index:int wait_ms:long complete:flag"),
    (859, "ENTER"): ("reserve_file", "priority:int created:long", "FileTicket ticket:long admitted:flag"),
    (859, "LEAVE"): ("return_file", "ticket:long", "long"),
    860: ("enter", "id:int limit:int", "Admission queue:int ticket:int admitted:flag"),
    861: ("leave", "id:int ticket:int", "Wakeup ticket:int idle:flag"),
    862: ("begin", "epochs:epochs current:int next_page:int? skips_left:int", "Window handle:int requested:int"),
    863: ("advance", "handle:int epochs:epochs requested:int next_page:int? more:flag filtered:flag", "Decision"),
    864: ("close", "handle:int", "flag"),
    865: ("subscription", "kind:int unread:flag force:flag now:long next_check:long? title:text", "flag"),
    866: ("cursor_progress", "handle:int epochs:epochs requested:int previous:text? next:text progressed:flag", "flag"),
    867: ("accept_page", "handle:int epochs:epochs requested:int next_page:int? more:flag filtered:flag previous:text? next:text? progressed:flag",
          "PageResult accepted:flag more:flag continuing:flag page:int"),
    868: ("begin_scoped", "epochs:epochs current:int next_page:int? skips_left:int cursor:text?",
          "ScopedWindow handle:int requested:int ticket:int"),
    869: ("accept_scoped", "handle:int epochs:epochs requested:int ticket:int next_page:int? more:flag filtered:flag next:text? progressed:flag",
          "PageStep accepted:flag more:flag continuing:flag page:int ticket:int cursor:cursor"),
    870: ("start_file", "id:text kind:text created:long folder:text storage:text total:int expected:long?", "long"),
    871: ("probe_file", "job:long online:flag units:units",
          "FileStep action:int done:int refill:flag"),
    872: ("save_file", "job:long connection:int now:long", "flag"),
    873: ("close_file", "job:long", "flag"),
}


def scheduling(banner):
    common = ROOT.parents[1] / "core/common/src/main/kotlin/com/raven/app/core/common"
    kt = banner + """package com.raven.app.core.common

object NativeScheduling {
    data class Epochs(val intent: Long, val session: Long, val route: Long)
    data class FileUnit(val name: String, val expected: Long?)
    sealed interface Decision {
        data object Stale : Decision
        data object Commit : Decision
        data class Continue(val page: Int) : Decision
    }
"""
    rs = banner + """use super::Epochs;
use crate::{media::{file_slots,flag,page_schedule}, put_int, wire::Reader};

pub fn run(kind: i32, data: &[u8]) -> Option<Vec<u8>> {
    let mut r=Reader(data);
    let mut out=Vec::new();
    let action = if matches!(kind, __TAGGED__) { r.text()? } else { "" };
    match (kind,action) {
"""
    rs = rs.replace("__TAGGED__", " | ".join(str(op) for op in sorted({key[0] for key in SCHEDULING if isinstance(key,tuple)})))
    types = {
        "int": ("Int", "r.int()?"), "long": ("Long", "r.long()?"),
        "bytes": ("ByteArray", "r.bytes()?"),
        "units": ("List<FileUnit>", "crate::media::file_execution::units(&mut r)?"),
        "cursor": ("String?", None),
        "text": ("String", "r.text()?"), "flag": ("Boolean", "flag(&mut r)?"),
        "epochs": ("Epochs", "Epochs{intent:r.long()?,session:r.long()?,route:r.long()?}"),
    }
    declared = set()
    for operation, (method, fields, result) in SCHEDULING.items():
        op, tag = operation if isinstance(operation, tuple) else (operation, None)
        args = dict(field.split(":") for field in fields.split())
        ret, *columns = result.split()
        if 870 <= op <= 873:
            rs += '        #[cfg(feature = "sqlite")]\n'
        if columns:
            columns = dict(c.split(":") for c in columns)
            params = ", ".join(f"val {camel(n)}: {types[t][0]}" for n,t in columns.items())
            if result not in declared:
                # Don't generate toString() with the opaque continuation.
                keyword = "class" if {"bytes", "cursor"}.intersection(columns.values()) else "data class"
                kt += f"\n    {keyword} {ret}({params})\n"
                declared.add(result)
        params, writes = [], []
        if tag:
            writes.append(f'text("{tag}")')
            rs += f'        ({op}, "{tag}") => {{\n'
        else:
            rs += f'        ({op}, _) => {{\n'
        for name, ty in args.items():
            n, t = camel(name), ty.removesuffix("?")
            ktype, read = types[t]
            if ty.endswith("?"):
                ktype += "?"
                writes.extend([f"flag({n} != null)", f"{n}?.let(::{t})"])
                read = f"if flag(&mut r)? {{ Some({read}) }} else {{ None }}"
            elif t == "epochs":
                writes.extend(f"long({n}.{part})" for part in ("intent","session","route"))
            elif t == "units":
                writes.extend([f"int({n}.size)", f"{n}.forEach {{ text(it.name); long(it.expected ?: -1L) }}"])
            else:
                writes.append(f"{t}({n})")
            params.append(f"{n}: {ktype}")
            rs += f"            let {name} = {read};\n"
        module = "page_schedule" if op == 857 else "file_slots" if op < 860 else "super"
        if 870 <= op <= 873:
            module = "crate::media::file_execution"
        call = f"{module}::{method}({', '.join(args)})?"
        if method in ("accept_page", "accept_scoped"):
            values = [name for name in args if name != "ticket"]
            if "previous" not in args:
                values.append("previous: None")
            ticket = "Some(ticket)" if "ticket" in args else "None"
            call = f"super::accept_page(super::PageResponse {{ {', '.join(values)} }}, {ticket})?"
        rs += "            r.finish()?;\n"
        if ret == "Decision":
            read = """when (val code = int()) {
            -1 -> Decision.Stale
            0 -> Decision.Commit
            1 -> Decision.Continue(int())
            else -> throw IllegalArgumentException("Invalid page decision $code")
        }"""
            rs += f"""            match {call} {{
                super::Decision::Stale => put_int(&mut out,-1),
                super::Decision::Commit => put_int(&mut out,0),
                super::Decision::Continue(page) => {{put_int(&mut out,1); put_int(&mut out,page);}}
            }}
"""
        elif ret == "long":
            ret, read = "Long", "long()"
            rs += f"            out.extend({call}.to_be_bytes());\n"
        elif ret == "flag":
            ret, read = "Boolean", "flag()"
            rs += f"            put_int(&mut out,i32::from({call}));\n"
        else:
            reads = ["if (flag()) text() else null" if t == "cursor" else t+"()" for t in columns.values()]
            read = f"{ret}({', '.join(reads)})"
            if method in ("accept_page", "accept_scoped"):
                rs += f"            let super::PageOutcome {{ {', '.join(columns)}, .. }} = {call};\n"
            else:
                rs += f"            let ({', '.join(columns)}) = {call};\n"
            for n,t in columns.items():
                if t == "cursor":
                    rs += f"""            if let Some(value) = {n}.as_ref().and_then(|v| v.text.as_deref()) {{
                put_int(&mut out, 1);
                crate::put_text(&mut out, value);
            }} else {{
                put_int(&mut out, 0);
            }}
"""
                elif t == "bytes":
                    rs += f"            put_int(&mut out, {n}.len() as i32); out.extend({n});\n"
                elif t == "long":
                    rs += f"            out.extend({n}.to_be_bytes());\n"
                else:
                    value = f"i32::from({n})" if t == "flag" else n
                    rs += f"            put_int(&mut out,{value});\n"
        rs += "        }\n"
        signature = ", ".join(params)
        if len(signature) > 76:
            signature = "\n        " + ",\n        ".join(params) + ",\n    "
        kt += f"""
    fun {camel(method)}({signature}): {ret} = checkNotNull(RustParsers.request({op}, {{
"""
        kt += "".join(f"        {line}\n" for line in writes)
        kt += f"""    }}) {{
        {read}
    }}) {{ "Native scheduling failed for {method}" }}
"""
    rs += """        _ => return None,
    }
    Some(out)
}
"""
    formatted = run(["rustfmt", "--edition", "2021"], input=rs, text=True,
                    capture_output=True, check=True).stdout
    yield ROOT / "crates/raven-core/src/orchestration/bridge.rs", formatted
    yield common / "NativeScheduling.kt", kt + "}\n"


def generate():
    banner = "// Generated by rust/raven-parsers/bindings/generate.py. Do not edit.\n"
    yield from scheduling(banner)
    yield from c_scheduling(ROOT, SCHEDULING, banner)
    kt = banner + """package com.raven.app.feature.settings.lansync

import com.raven.app.core.common.RustParsers
import java.io.IOException

internal object NativeLanSync {
    class Reply<T : Any>(val status: Int, private val payload: T?) {
        fun requireValue(): T {
            checkLanStatus(status)
            return checkNotNull(payload)
        }
    }

    class Binding(val handle: Int, val port: Int)
    class Event(val handle: Int, val host: String)
    class Proof(val status: Int, val remoteError: ByteArray?)
    class Peer(val host: String, val beacon: String)
    class Media(val size: Long, val sha256: String)
"""
    rs = banner + """use crate::{put_int, put_text, wire::Reader};
pub fn run(kind: i32, data: &[u8]) -> Option<Vec<u8>> {
    let mut r = Reader(data);
    let mut out = vec![0; 4];
    let discovery = if kind == 808 { (r.int()?, r.int()?) } else { (0, -1) };
    let result = match (kind, discovery.1) {
"""
    for operation, (method, fields, result) in SCHEMA.items():
        op, mode = operation if isinstance(operation, tuple) else (operation, None)
        args = dict(field.split(":") for field in fields.split())
        params = ", ".join(f"{camel(n)}: {TYPES[t][0]}" for n, t in args.items())
        ret, read, encode = RESULTS[result]
        request = "cryptoRequest" if "bytes" in args.values() else "request"
        if len(params) > 76:
            params = "\n        " + params.replace(", ", ",\n        ") + ",\n    "
        return_type = ret if result == "proof" else f"Reply<{ret}>"
        decode_result = read if result == "proof" else f"Reply(status, if (status == 0) {read} else null)"
        kt += f"""
    fun {camel(method)}({params}): {return_type} {{
        val value = RustParsers.{request}({op}, {{
"""
        rs += f"        ({op}, {mode if mode is not None else '_'}) => {{\n"
        for name, ty in args.items():
            _, write, decode = TYPES[ty]
            kt += f"            {write}({camel(name)})\n"
            if mode is not None and name == "id":
                kt += f"            int({mode})\n"
                decode = "discovery.0"
            rs += f"            let {name} = {decode};\n"
        kt += f"""        }}) {{
            val status = int()
            {decode_result}
        }}
        if (value == null) throw IOException("局域网传输接口响应无效")
        return value
    }}
"""
        names = "host, port, loopback" if method == "connect" else ", ".join(args)
        call = f"super::{method}({names})"
        if op == 807:
            call = "super::discovery::start(loopback,beacon)"
        elif op == 808:
            targets = "&targets" if mode else "&[]"
            call = f"super::discovery::discover(id, {mode}, {targets}, &mut out)"
        elif op == 809:
            call = "super::discovery::stop(id)"
        elif op == 816:
            call = "super::protocol::begin(id)"
        elif op == 817:
            call = "super::protocol::confirm(id, client, server)"
        elif method == "describe_media":
            call = "super::transfer::describe(id, path)"
        elif method in {"send_media","receive_media"}:
            expected = "Some((sha256,tag))" if method == "receive_media" else "None"
            call = f"super::transfer::Package {{ id, path, size, sequence, key, client, server }}.transfer({expected})"
        rs += f"            r.finish()?;\n            {call}{encode}\n        }}\n"
    rs += """        _ => return None,
    };
    if let Err(error) = result {
        out[..4].copy_from_slice(&(error as i32).to_be_bytes());
    }
    Some(out)
}
"""
    formatted = run(["rustfmt", "--edition", "2021"], input=rs, text=True,
                    capture_output=True, check=True).stdout
    yield ROOT / "crates/raven-core/src/lansync/bridge.rs", formatted
    yield KOTLIN / "NativeLanSync.kt", kt + "}\n"


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--check", action="store_true")
    args = parser.parse_args()
    for path, contents in generate():
        if args.check:
            if path.read_text(encoding="utf-8") != contents:
                raise SystemExit(f"Stale generated binding: {path}")
        else:
            path.write_text(contents, encoding="utf-8", newline="\n")
