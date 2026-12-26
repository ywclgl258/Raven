//! One authenticated module per isolated Android worker process. Deliberately
//! no WASI, imports, filesystem, JNI callbacks, or access to host operation IDs.
use jni::{
    objects::{JByteArray, JClass},
    sys::{jboolean, jbyteArray, jint, jlong},
    JNIEnv,
};
use std::{
    panic::{catch_unwind, AssertUnwindSafe},
    ptr::null_mut,
    sync::{Mutex, OnceLock},
};
use wasmi::{
    Config, Engine, Linker, Memory, Module, Store, StoreLimits, StoreLimitsBuilder, TypedFunc,
};

const MODULE_MAX: usize = 6 << 20;
const EXECUTION_BUDGET: u64 = 2_000_000_000;
struct Parser {
    store: Store<StoreLimits>,
    memory: Memory,
    reserve: TypedFunc<i32, i32>,
    parse: TypedFunc<(i32, i64, i32, i32), i64>,
}
static PARSER: OnceLock<Mutex<Parser>> = OnceLock::new();

impl Parser {
    fn open(bytes: &[u8]) -> Option<Self> {
        if bytes.len() > MODULE_MAX {
            return None;
        }
        let mut config = Config::default();
        config.consume_fuel(true);
        let engine = Engine::new(&config);
        let module = Module::new(&engine, bytes).ok()?;
        if module.imports().next().is_some() {
            return None;
        }
        let limits = StoreLimitsBuilder::new()
            .memory_size(96 << 20)
            .table_elements(65536)
            .instances(1)
            .tables(1)
            .memories(1)
            .build();
        let mut store = Store::new(&engine, limits);
        store.limiter(|s| s);
        store.set_fuel(EXECUTION_BUDGET).ok()?;
        let instance = Linker::new(&engine)
            .instantiate_and_start(&mut store, &module)
            .ok()?;
        let memory = instance.get_memory(&store, "memory")?;
        let reserve = instance.get_typed_func(&store, "reserve").ok()?;
        let parse = instance.get_typed_func(&store, "parse").ok()?;
        Some(Self {
            store,
            memory,
            reserve,
            parse,
        })
    }
    fn invoke(&mut self, input: &[u8], args: (i32, i64, i32, i32)) -> Result<Option<Vec<u8>>, ()> {
        if input.len() > crate::MAX_BYTES {
            return Err(());
        }
        self.store.set_fuel(EXECUTION_BUDGET).map_err(|_| ())?;
        let addr = self
            .reserve
            .call(&mut self.store, input.len() as i32)
            .map_err(|_| ())?;
        self.memory
            .write(&mut self.store, addr as usize, input)
            .map_err(|_| ())?;
        let pair = self.parse.call(&mut self.store, args).map_err(|_| ())? as u64;
        if pair == 0 {
            return Ok(None);
        }
        let offset = (pair >> 32) as usize;
        let len = pair as u32 as usize;
        if len > crate::MAX_BYTES {
            return Err(());
        }
        let bytes = self
            .memory
            .data(&self.store)
            .get(offset..offset.checked_add(len).ok_or(())?)
            .ok_or(())?;
        Ok(Some(bytes.to_vec()))
    }
}

#[no_mangle]
pub extern "system" fn Java_com_raven_app_core_common_WorkerInterpreter_install(
    env: JNIEnv,
    _: JClass,
    module: JByteArray,
) -> jboolean {
    catch_unwind(AssertUnwindSafe(|| {
        if PARSER.get().is_some() || env.get_array_length(&module).ok()? as usize > MODULE_MAX {
            return None;
        }
        let parser = Parser::open(&env.convert_byte_array(&module).ok()?)?;
        PARSER.set(Mutex::new(parser)).ok()
    }))
    .ok()
    .flatten()
    .is_some() as jboolean
}

#[no_mangle]
pub extern "system" fn Java_com_raven_app_core_common_WorkerInterpreter_invoke(
    mut env: JNIEnv,
    _: JClass,
    input: JByteArray,
    kind: jint,
    arg: jlong,
    limit: jint,
    asc: jint,
) -> jbyteArray {
    let result = catch_unwind(AssertUnwindSafe(|| {
        if env.get_array_length(&input).map_err(|_| ())? as usize > crate::MAX_BYTES {
            return Err(());
        }
        let bytes = env.convert_byte_array(&input).map_err(|_| ())?;
        let mut parser = PARSER.get().ok_or(())?.lock().map_err(|_| ())?;
        parser.invoke(&bytes, (kind, arg, limit, asc))
    }));
    match result {
        Ok(Ok(Some(out))) => env
            .byte_array_from_slice(&out)
            .map(|a| a.into_raw())
            .unwrap_or(null_mut()),
        Ok(Ok(None)) => null_mut(),
        _ => {
            if !env.exception_check().unwrap_or(true) {
                let _ = env.throw_new(
                    "java/lang/IllegalStateException",
                    "Site parser failed or exceeded resource limits",
                );
            }
            null_mut()
        }
    }
}
