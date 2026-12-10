//! Android JNI boundary. Java owns each handle and serializes its use and destruction.
use adblock::lists::ParseOptions;
use adblock::request::Request;
use adblock::resources::Resource;
use adblock::{Engine, FilterSet};
use jni::objects::{JByteArray, JClass, JIntArray, JObjectArray, JString};
use jni::sys::{jlong, jstring};
use jni::JNIEnv;
use std::collections::HashSet;
use std::ptr;

struct Filters {
    engine: Engine,
    popup: Engine,
    document_allow: Engine,
    elemhide_allow: Engine,
    classes: HashSet<String>,
    ids: HashSet<String>,
}

// Retain the keys of generic selectors so the stylesheet also covers elements inserted later.
// Domain restrictions and selector exceptions are evaluated by the engine for each document.
fn generic_keys(text: &str, classes: &mut HashSet<String>, ids: &mut HashSet<String>) {
    for line in text.lines() {
        let Some(selector) = line.trim().strip_prefix("##") else {
            continue;
        };
        let (prefix, name) = match selector.as_bytes().first() {
            Some(b'.' | b'#') => selector.split_at(1),
            _ => continue,
        };
        let key: String = name
            .chars()
            .take_while(|c| c.is_alphanumeric() || *c == '_' || *c == '-')
            .collect();
        if !key.is_empty() {
            if prefix == "." {
                classes.insert(key);
            } else {
                ids.insert(key);
            }
        }
    }
}

// WebView reports new windows and document lifetimes separately from subresource requests.
// Use the same engine for these rule categories, retaining anchors, domains and exceptions.
fn page_rules(
    text: &str,
    popup: &mut String,
    document_allow: &mut String,
    elemhide_allow: &mut String,
) -> i32 {
    let mut extra = 0;
    for line in text.lines() {
        if line.starts_with('!') || line.contains("##") || line.contains("#@#") {
            continue;
        }
        let Some((pattern, options)) = line.rsplit_once('$') else {
            continue;
        };
        let opts: Vec<_> = options.split(',').collect();
        if pattern.starts_with("@@") && opts.iter().any(|o| matches!(*o, "document" | "doc")) {
            document_allow.push_str(line);
            document_allow.push('\n');
        }
        for (name, out) in [("popup", &mut *popup), ("elemhide", &mut *elemhide_allow)] {
            if !opts.contains(&name) || (name == "elemhide" && !pattern.starts_with("@@")) {
                continue;
            }
            let mapped: Vec<_> = opts
                .iter()
                .map(|&o| if o == name { "document" } else { o })
                .collect();
            out.push_str(pattern);
            out.push('$');
            out.push_str(&mapped.join(","));
            out.push('\n');
            extra += 1;
        }
    }
    extra
}

fn compile(
    env: &mut JNIEnv,
    lists: JObjectArray,
    resources: JByteArray,
    counts: JIntArray,
) -> Option<Filters> {
    let mut set = FilterSet::new(false);
    let mut popup = String::new();
    let mut documents = String::new();
    let mut elemhide = String::new();
    let mut added = Vec::new();
    let mut classes = HashSet::new();
    let mut ids = HashSet::new();
    for i in 0..env.get_array_length(&lists).ok()? {
        let array = JByteArray::from(env.get_object_array_element(&lists, i).ok()?);
        let text = String::from_utf8(env.convert_byte_array(&array).ok()?).ok()?;
        generic_keys(&text, &mut classes, &mut ids);
        added.push(page_rules(&text, &mut popup, &mut documents, &mut elemhide));
        set.add_filter_list(text, ParseOptions::default());
    }
    let mut engine = Engine::new_with_filter_set(set);
    let totals: Vec<i32> = engine
        .get_debug_info()
        .source_info
        .iter()
        .zip(added)
        .map(|(s, extra)| (s.network_filter_count + s.cosmetic_filter_count) as i32 + extra)
        .collect();
    env.set_int_array_region(&counts, 0, &totals).ok()?;
    let bytes = env.convert_byte_array(&resources).ok()?;
    let resources: Vec<Resource> = serde_json::from_slice(&bytes).ok()?;
    engine.use_resources(
        resources
            .into_iter()
            .filter(|r| !r.name.starts_with("trusted-")),
    );
    Some(Filters {
        engine,
        classes,
        ids,
        popup: Engine::new_with_list_text(popup),
        document_allow: Engine::new_with_list_text(documents),
        elemhide_allow: Engine::new_with_list_text(elemhide),
    })
}

#[no_mangle]
pub extern "system" fn Java_com_rc_novelreader_browser_FilterEngine_build(
    mut env: JNIEnv,
    _: JClass,
    lists: JObjectArray,
    resources: JByteArray,
    counts: JIntArray,
) -> jlong {
    std::panic::catch_unwind(std::panic::AssertUnwindSafe(|| {
        compile(&mut env, lists, resources, counts)
    }))
    .ok()
    .flatten()
    .map_or(0, |state| Box::into_raw(Box::new(state)) as jlong)
}

#[no_mangle]
pub extern "system" fn Java_com_rc_novelreader_browser_FilterEngine_free(
    _: JNIEnv,
    _: JClass,
    handle: jlong,
) {
    if handle != 0 {
        unsafe { drop(Box::from_raw(handle as *mut Filters)) }
    }
}

fn text(env: &mut JNIEnv, s: &JString) -> Option<String> {
    env.get_string(s).ok().map(Into::into)
}

fn java_result(env: &mut JNIEnv, s: &str) -> jstring {
    env.new_string(s).map_or(ptr::null_mut(), |v| v.into_raw())
}

#[no_mangle]
pub extern "system" fn Java_com_rc_novelreader_browser_FilterEngine_check(
    mut env: JNIEnv,
    _: JClass,
    handle: jlong,
    target: JString,
    source: JString,
    kind: JString,
    method: JString,
) -> jstring {
    let state = unsafe { &*(handle as *const Filters) };
    let result = std::panic::catch_unwind(std::panic::AssertUnwindSafe(|| {
        let source = text(&mut env, &source)?;
        let kind = text(&mut env, &kind)?;
        let target = text(&mut env, &target)?;
        let method = text(&mut env, &method)?;
        let popup = kind == "popup";
        let req = Request::new(
            &target,
            &source,
            if popup { "document" } else { &kind },
            &method,
        )
        .ok()?;
        let mut hit = state.engine.check_network_request_subset(&req, false, true);
        if !hit.important {
            let page = Request::new(&source, &source, "document", "GET").ok()?;
            if state
                .document_allow
                .check_network_request_subset(&page, false, true)
                .exception
                .is_some()
            {
                return Some("allow".to_owned());
            }
            if popup {
                let window = state.popup.check_network_request_subset(&req, false, true);
                if window.important
                    || window.exception.is_some()
                    || (window.should_block() && hit.exception.is_none())
                {
                    hit = window;
                }
            }
        }
        if hit.should_block() {
            Some(hit.redirect.unwrap_or_else(|| "block".to_owned()))
        } else {
            hit.exception.map(|_| "allow".to_owned())
        }
    }));
    result
        .ok()
        .flatten()
        .map_or(ptr::null_mut(), |s| java_result(&mut env, &s))
}

#[no_mangle]
pub extern "system" fn Java_com_rc_novelreader_browser_FilterEngine_cosmetics(
    mut env: JNIEnv,
    _: JClass,
    handle: jlong,
    url: JString,
) -> jstring {
    let state = unsafe { &*(handle as *const Filters) };
    let Some(url) = text(&mut env, &url) else {
        return ptr::null_mut();
    };
    let result = std::panic::catch_unwind(std::panic::AssertUnwindSafe(|| {
        if let Ok(page) = Request::new(&url, &url, "document", "GET") {
            if [&state.document_allow, &state.elemhide_allow]
                .iter()
                .any(|engine| {
                    engine
                        .check_network_request_subset(&page, false, true)
                        .exception
                        .is_some()
                })
            {
                return "{}".to_owned();
            }
        }
        let mut res = state.engine.url_cosmetic_resources(&url);
        if !res.generichide {
            res.hide_selectors
                .extend(state.engine.hidden_class_id_selectors(
                    &state.classes,
                    &state.ids,
                    &res.exceptions,
                ));
        }
        let mut css = String::new();
        for selector in res.hide_selectors {
            css.push_str(&selector);
            css.push_str("{display:none!important}\n");
        }
        let actions: Vec<serde_json::Value> = res
            .procedural_actions
            .iter()
            .filter_map(|s| serde_json::from_str(s).ok())
            .collect();
        serde_json::json!({"css": css, "actions": actions, "script": res.injected_script,
            "generic": !res.generichide, "exceptions": res.exceptions})
        .to_string()
    }));
    result.map_or(ptr::null_mut(), |s| java_result(&mut env, &s))
}
