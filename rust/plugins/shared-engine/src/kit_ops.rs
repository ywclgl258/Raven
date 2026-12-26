/// Pure parsing host-kit abstraction so shared engines can run identically inside
/// `wasm32-wasip2` guest plugins (backed by WIT `host-kit`) and in native `cargo test`
/// (backed by `raven_plugin_host::kit`).
pub trait KitOps {
    fn normalize_url(&self, raw: &str) -> String;
    fn resolve_url(&self, base: &str, relative: &str) -> Option<String>;
    fn clean_text(&self, raw: &str) -> String;
    fn decode_html_entities(&self, raw: &str) -> String;
    fn deduplicate_image_ext(&self, raw: &str) -> String;
    fn strip_fragment(&self, raw: &str) -> String;

    fn html_select_text(&self, html: &str, selector: &str) -> Vec<String>;
    fn html_select_attr(&self, html: &str, selector: &str, attr: &str) -> Vec<String>;
    fn html_select_html(&self, html: &str, selector: &str) -> Vec<String>;
    fn html_select_first_text(&self, html: &str, selector: &str) -> Option<String>;
    fn html_select_first_attr(&self, html: &str, selector: &str, attr: &str) -> Option<String>;

    fn regex_find(&self, pattern: &str, input: &str, group: u32) -> Option<String>;
    fn regex_find_all(&self, pattern: &str, input: &str, group: u32) -> Vec<String>;

    fn base62_unpack_all(&self, html: &str) -> Vec<String>;
    fn js_extract_brace_object(&self, source: &str, marker: &str) -> Option<String>;
    fn js_extract_string_var(&self, source: &str, var_name: &str) -> Option<String>;

    fn json_get_string(&self, json: &str, path: &str) -> Option<String>;
    fn json_get_i64(&self, json: &str, path: &str) -> Option<i64>;
    fn json_get_array(&self, json: &str, path: &str) -> Vec<String>;

    fn md5_hex(&self, input: &str) -> String;
}

#[derive(Debug, Clone, PartialEq, Eq)]
pub struct ParsedCard {
    pub site_id: String,
    pub id: String,
    pub title: String,
    pub url: String,
    pub cover_url: String,
    pub subtitle: Option<String>,
    pub duration_seconds: Option<u32>,
    pub page_count: Option<u32>,
    pub tags: Vec<String>,
}

#[derive(Debug, Clone, PartialEq, Eq)]
pub struct ParsedPage {
    pub items: Vec<ParsedCard>,
    pub page: u32,
    pub has_next: bool,
}

#[derive(Debug, Clone, PartialEq, Eq)]
pub struct ParsedStream {
    pub label: String,
    pub url: String,
    pub quality_height: Option<u32>,
    pub mime_type: Option<String>,
    pub is_hls: bool,
}

#[derive(Debug, Clone, PartialEq, Eq)]
pub struct ParsedSubtitle {
    pub label: String,
    pub language: String,
    pub url: String,
    pub mime_type: Option<String>,
}

#[derive(Debug, Clone, PartialEq, Eq)]
pub struct ParsedGalleryPages {
    pub image_urls: Vec<String>,
    pub pagination_urls: Vec<String>,
}

#[derive(Debug, Clone, PartialEq, Eq)]
pub struct ParsedChapter {
    pub id: String,
    pub title: String,
    pub url: String,
    pub order: u32,
    pub updated_label: Option<String>,
}

#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub struct ParsedStripSlice {
    pub source_top: u32,
    pub destination_top: u32,
    pub height: u32,
}
