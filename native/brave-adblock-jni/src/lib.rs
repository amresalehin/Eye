use adblock::engine::Engine;
use adblock::lists::{FilterSet, ParseOptions};
use adblock::request::Request;
use jni::objects::{JByteArray, JClass, JString};
use jni::sys::{jboolean, jint, JNI_FALSE, JNI_TRUE};
use jni::JNIEnv;
use std::sync::{Arc, Mutex, OnceLock, RwLock};

const ENGINE_VERSION: &str = "brave-adblock-rust-0.13.7";
const MAX_COSMETIC_SELECTORS: usize = 4000;

static ENGINE_SLOT: OnceLock<RwLock<Option<Arc<Mutex<Engine>>>>> = OnceLock::new();

fn engine_slot() -> &'static RwLock<Option<Arc<Mutex<Engine>>>> {
    ENGINE_SLOT.get_or_init(|| RwLock::new(None))
}

fn current_engine() -> Option<Arc<Mutex<Engine>>> {
    engine_slot().read().ok().and_then(|guard| guard.clone())
}

fn store_engine(engine: Engine) {
    if let Ok(mut guard) = engine_slot().write() {
        *guard = Some(Arc::new(Mutex::new(engine)));
    }
}

fn empty_jstring<'local>(env: &JNIEnv<'local>) -> JString<'local> {
    env.new_string("").unwrap_or_else(|_| JString::default())
}

#[no_mangle]
pub extern "system" fn Java_com_amresalehin_emregallery_data_BraveAdBlockNative_nativeInitFromFilterLists<
    'local,
>(
    mut env: JNIEnv<'local>,
    _class: JClass<'local>,
    lists_text: JString<'local>,
) -> jint {
    let text: String = match env.get_string(&lists_text) {
        Ok(s) => s.into(),
        Err(_) => return -1,
    };
    if text.trim().is_empty() {
        return 0;
    }

    let line_count = text
        .lines()
        .filter(|line| {
            let trimmed = line.trim();
            !trimmed.is_empty() && !trimmed.starts_with('!') && !trimmed.starts_with('[')
        })
        .count();

    let mut filter_set = FilterSet::new(false);
    filter_set.add_filter_list(text, ParseOptions::default());
    let engine = Engine::new_with_filter_set(filter_set);
    store_engine(engine);

    line_count.min(i32::MAX as usize) as jint
}

#[no_mangle]
pub extern "system" fn Java_com_amresalehin_emregallery_data_BraveAdBlockNative_nativeInitFromSerialized<
    'local,
>(
    env: JNIEnv<'local>,
    _class: JClass<'local>,
    serialized: JByteArray<'local>,
) -> jboolean {
    let bytes = match env.convert_byte_array(&serialized) {
        Ok(b) if !b.is_empty() => b,
        _ => return JNI_FALSE,
    };

    let mut engine = Engine::default();
    if engine.deserialize(&bytes).is_ok() {
        store_engine(engine);
        JNI_TRUE
    } else {
        JNI_FALSE
    }
}

#[no_mangle]
pub extern "system" fn Java_com_amresalehin_emregallery_data_BraveAdBlockNative_nativeSerialize<
    'local,
>(
    env: JNIEnv<'local>,
    _class: JClass<'local>,
) -> JByteArray<'local> {
    let Some(engine_arc) = current_engine() else {
        return JByteArray::default();
    };
    let bytes = match engine_arc.lock() {
        Ok(engine) => engine.serialize(),
        Err(_) => return JByteArray::default(),
    };
    env.byte_array_from_slice(&bytes)
        .unwrap_or_else(|_| JByteArray::default())
}

#[no_mangle]
pub extern "system" fn Java_com_amresalehin_emregallery_data_BraveAdBlockNative_nativeCheckNetworkRequest<
    'local,
>(
    mut env: JNIEnv<'local>,
    _class: JClass<'local>,
    url: JString<'local>,
    source_url: JString<'local>,
    request_type: JString<'local>,
) -> jboolean {
    let Some(engine_arc) = current_engine() else {
        return JNI_FALSE;
    };
    let url_str: String = match env.get_string(&url) {
        Ok(s) => s.into(),
        Err(_) => return JNI_FALSE,
    };
    let source_str: String = match env.get_string(&source_url) {
        Ok(s) => s.into(),
        Err(_) => String::new(),
    };
    let type_str: String = match env.get_string(&request_type) {
        Ok(s) => s.into(),
        Err(_) => "other".to_string(),
    };

    let req = match Request::new(&url_str, &source_str, &type_str, "GET") {
        Ok(r) => r,
        Err(_) => return JNI_FALSE,
    };

    let matched = match engine_arc.lock() {
        Ok(engine) => {
            let res = engine.check_network_request(&req);
            res.filter.is_some() && (res.important || res.exception.is_none())
        }
        Err(_) => false,
    };

    if matched { JNI_TRUE } else { JNI_FALSE }
}

#[no_mangle]
pub extern "system" fn Java_com_amresalehin_emregallery_data_BraveAdBlockNative_nativeGetCosmeticHideCss<
    'local,
>(
    mut env: JNIEnv<'local>,
    _class: JClass<'local>,
    url: JString<'local>,
) -> JString<'local> {
    let Some(engine_arc) = current_engine() else {
        return empty_jstring(&env);
    };
    let url_str: String = match env.get_string(&url) {
        Ok(s) => s.into(),
        Err(_) => return empty_jstring(&env),
    };
    if url_str.is_empty() {
        return empty_jstring(&env);
    }

    let selectors: Vec<String> = match engine_arc.lock() {
        Ok(engine) => {
            let resources = engine.url_cosmetic_resources(&url_str);
            resources
                .hide_selectors
                .into_iter()
                .filter(|s| !s.is_empty() && !s.contains('\n') && !s.contains('\r'))
                .take(MAX_COSMETIC_SELECTORS)
                .collect()
        }
        Err(_) => return empty_jstring(&env),
    };

    if selectors.is_empty() {
        return empty_jstring(&env);
    }

    // Chunk selectors into safe CSS rule blocks (200 selectors per rule) so browsers
    // do not drop an entire monolithic rule if one selector is unsupported.
    let mut css = String::new();
    for chunk in selectors.chunks(200) {
        css.push_str(&chunk.join(","));
        css.push_str("{display:none!important;visibility:hidden!important;}");
    }

    env.new_string(&css).unwrap_or_else(|_| JString::default())
}

#[no_mangle]
pub extern "system" fn Java_com_amresalehin_emregallery_data_BraveAdBlockNative_nativeIsLoaded<
    'local,
>(
    _env: JNIEnv<'local>,
    _class: JClass<'local>,
) -> jboolean {
    if current_engine().is_some() {
        JNI_TRUE
    } else {
        JNI_FALSE
    }
}

#[no_mangle]
pub extern "system" fn Java_com_amresalehin_emregallery_data_BraveAdBlockNative_nativeVersion<
    'local,
>(
    env: JNIEnv<'local>,
    _class: JClass<'local>,
) -> JString<'local> {
    env.new_string(ENGINE_VERSION)
        .unwrap_or_else(|_| JString::default())
}
