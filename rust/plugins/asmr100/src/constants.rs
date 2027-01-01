use raven_shared_kit::{CapabilityFlags, MediaKind, PacingPolicy, SiteDescriptor};

pub const SITE_ID: &str = "asmr100";
pub const SITE_NAME: &str = "ASMR Online";
pub const VERSION: &str = "1.0.0";
pub const BASE_URL: &str = "https://www.asmr-100.com";
pub const API_BASE: &str = "https://api.asmr-200.com";
pub const DEFAULT_REFERER: &str = "https://www.asmr-100.com/";

pub const API_BASE_CANDIDATES: &[&str] = &[
    "https://api.asmr-200.com",
    "https://api.asmr-300.com",
    "https://api.asmr-100.com",
    "https://api.asmr.one",
];

pub const WEB_HOSTS: &[&str] = &[
    "www.asmr-100.com",
    "asmr-100.com",
    "www.asmr-200.com",
    "asmr-200.com",
    "www.asmr-300.com",
    "asmr-300.com",
    "www.asmr.one",
    "asmr.one",
];

pub const API_HOSTS: &[&str] = &[
    "api.asmr-200.com",
    "api.asmr-300.com",
    "api.asmr-100.com",
    "api.asmr.one",
];

pub const MEDIA_HOSTS: &[&str] = &["kiko-play-niptan.one"];

pub const PAGE_SIZE: u32 = 24;
pub const DIRECTORY_PAGE_SIZE: u32 = 50;
pub const RELATED_PAGE_SIZE: u32 = 10;

pub const SECTION_RECENT: &str = "recent";
pub const SECTION_POPULAR: &str = "popular";
pub const SECTION_RECOMMENDER: &str = "recommender";
pub const SECTION_RECOMMEND: &str = "recommend";
pub const SECTION_SUBTITLED: &str = "subtitled";
pub const SECTION_CHINESE: &str = "chinese";
pub const SECTION_TOP_RATED: &str = "top-rated";
pub const SECTION_ALL_AGES: &str = "all-ages";
pub const SECTION_R15: &str = "r15";
pub const SECTION_R18: &str = "r18";
pub const SECTION_BINAURAL: &str = "binaural";
pub const SECTION_EAR_CLEANING: &str = "ear-cleaning";
pub const SECTION_WHISPER: &str = "whisper";
pub const SECTION_RANDOM: &str = "random";

pub const DIR_TAGS: &str = "tags";
pub const DIR_VAS: &str = "vas";
pub const DIR_CIRCLES: &str = "circles";

pub const VA_PREFIX: &str = "va:";
pub const CIRCLE_PREFIX: &str = "circle:";

pub const SECRET_BEARER_TOKEN: &str = "bearer_token";
pub const SECRET_USERNAME: &str = "username";
pub const SECRET_RECOMMENDER_UUID: &str = "recommender_uuid";
pub const AUTH_LOGIN_PATH: &str = "/api/auth/me";

pub fn descriptor() -> SiteDescriptor {
    let mut allowed_hosts: Vec<String> = WEB_HOSTS.iter().map(|h| (*h).to_string()).collect();
    for host in API_HOSTS {
        allowed_hosts.push((*host).to_string());
    }
    SiteDescriptor {
        id: SITE_ID.to_string(),
        name: SITE_NAME.to_string(),
        primary_kind: MediaKind::Audio,
        supported_kinds: vec![MediaKind::Audio],
        version: VERSION.to_string(),
        base_url: BASE_URL.to_string(),
        allowed_hosts,
        media_hosts: MEDIA_HOSTS.iter().map(|h| (*h).to_string()).collect(),
        account_bucket: SITE_ID.to_string(),
        capabilities: CapabilityFlags {
            feed: true,
            video: true,
            gallery: false,
            novel: false,
            search: true,
            directory: true,
            series: false,
            comments: false,
            auth: true,
            media_unwrap: false,
            image_unscramble: false,
            link_resolve: true,
            account_write: false,
        },
        pacing: PacingPolicy {
            min_interval_ms: 400,
            image_interval_ms: 150,
            burst: 2,
            rate_limit_cooldown_ms: 5_000,
            pace_media_requests: false,
            pace_image_hosts: false,
        },
    }
}

pub fn matches_web_host(host: &str) -> bool {
    let lower = host.trim().to_ascii_lowercase();
    WEB_HOSTS.iter().any(|h| *h == lower)
}

pub fn is_api_host(host: &str) -> bool {
    let lower = host.trim().to_ascii_lowercase();
    API_HOSTS.iter().any(|h| *h == lower)
}
