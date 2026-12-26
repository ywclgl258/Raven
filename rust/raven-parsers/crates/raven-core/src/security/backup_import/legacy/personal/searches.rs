//! Preserve the legacy UUID.nameUUIDFromBytes input: declaration order,
//! omitted default values and sorted language keys, before normalizing sites.
use super::{
    entries, field, language, nonblank, rows, site_id, string, trim, valid_id, HashMap, HashSet,
    Object, Payload,
};
use serde::{Serialize, Serializer};
use serde_json::{json, Value};

fn generated_id(
    kind: &str,
    record: &impl Serialize,
    counts: &mut HashMap<String, usize>,
) -> Option<String> {
    let encoded = serde_json::to_string(record).ok()?;
    let ordinal = counts.get(&encoded).copied().unwrap_or_default();
    let mut bytes = md5::compute(format!("R34V:{kind}:{ordinal}:{encoded}")).0;
    counts.insert(encoded, ordinal + 1);
    // UUID version 3 and RFC 4122 variant, as used for legacy record identity.
    bytes[6] = (bytes[6] & 0x0f) | 0x30;
    bytes[8] = (bytes[8] & 0x3f) | 0x80;
    let hex = format!("{:032x}", u128::from_be_bytes(bytes));
    Some(format!(
        "{}-{}-{}-{}-{}",
        &hex[..8],
        &hex[8..12],
        &hex[12..16],
        &hex[16..20],
        &hex[20..]
    ))
}

fn category(raw: &str) -> Option<Option<String>> {
    let text = trim(raw).to_uppercase();
    match text.as_str() {
        "" => Some(None),
        "VIDEO" | "COMIC" | "PHOTO" => Some(Some(text)),
        _ => None,
    }
}

fn default_rule(rule: &str) -> bool {
    rule == "UNFINISHED"
}

#[derive(Serialize)]
struct SmartShelf {
    #[serde(skip_serializing_if = "String::is_empty")]
    id: String,
    #[serde(skip_serializing_if = "String::is_empty")]
    name: String,
    #[serde(skip_serializing_if = "default_rule")]
    rule: String,
    #[serde(skip_serializing_if = "String::is_empty")]
    category: String,
    #[serde(skip_serializing_if = "String::is_empty")]
    source: String,
}

fn smart_shelves(root: &Object<'_>, at: i64, out: &mut Payload) -> Option<()> {
    let mut counts = HashMap::new();
    let mut ids = HashSet::new();
    out.array("smartShelves", |out| {
        rows(root, "smartShelves", 1000, |_, row| {
            let mut shelf = SmartShelf {
                id: string(&row, "id")?,
                name: string(&row, "name")?,
                rule: field(&row, "rule", "UNFINISHED".to_owned())?,
                category: string(&row, "category")?,
                source: string(&row, "source")?,
            };
            if !matches!(
                shelf.rule.as_str(),
                "UNFINISHED" | "OFFLINE_UNSEEN" | "RECENT"
            ) {
                return None;
            }
            if trim(&shelf.id).is_empty() {
                shelf.id = generated_id("shelf", &shelf, &mut counts)?;
            }
            if !valid_id(&shelf.id) || !ids.insert(shelf.id.clone()) {
                return None;
            }
            out.row(&json!({
                "id": shelf.id,
                "name": shelf.name,
                "rule": shelf.rule,
                "mediaKindFilter": category(&shelf.category)?,
                "siteIdFilter": site_id(&shelf.source),
                "createdAt": at
            }))
        })
    })
}

fn is_default<T: Default + PartialEq>(value: &T) -> bool {
    value == &T::default()
}

#[derive(Serialize, Default, PartialEq)]
#[serde(rename_all = "camelCase")]
struct Filter {
    #[serde(skip_serializing_if = "is_default")]
    year: i32,
    #[serde(skip_serializing_if = "is_default")]
    month: i32,
    #[serde(skip_serializing_if = "is_default")]
    min_duration_sec: i32,
    #[serde(skip_serializing_if = "is_default")]
    max_duration_sec: i32,
    #[serde(skip_serializing_if = "String::is_empty")]
    brand: String,
    #[serde(skip_serializing_if = "String::is_empty")]
    category: String,
    #[serde(skip_serializing_if = "is_default")]
    min_rating: i32,
    #[serde(skip_serializing_if = "is_default")]
    min_pages: i32,
    #[serde(skip_serializing_if = "is_default")]
    max_pages: i32,
}

impl Filter {
    fn read(row: &Object<'_>) -> Option<Self> {
        let raw: Object<'_> = field(row, "filter", HashMap::new())?;
        Some(Self {
            year: field(&raw, "year", 0)?,
            month: field(&raw, "month", 0)?,
            min_duration_sec: field(&raw, "minDurationSec", 0)?,
            max_duration_sec: field(&raw, "maxDurationSec", 0)?,
            brand: string(&raw, "brand")?,
            category: string(&raw, "category")?,
            min_rating: field(&raw, "minRating", 0)?,
            min_pages: field(&raw, "minPages", 0)?,
            max_pages: field(&raw, "maxPages", 0)?,
        })
    }
}

fn sorted_languages<S: Serializer>(
    languages: &[(String, String)],
    serializer: S,
) -> Result<S::Ok, S::Error> {
    let mut pairs = languages
        .iter()
        .map(|(key, lang)| (key, lang))
        .collect::<Vec<_>>();
    pairs.sort_unstable_by(|(a, _), (b, _)| a.encode_utf16().cmp(b.encode_utf16()));
    serializer.collect_map(pairs)
}

#[derive(Serialize)]
#[serde(rename_all = "camelCase")]
struct Search {
    #[serde(skip_serializing_if = "String::is_empty")]
    name: String,
    #[serde(skip_serializing_if = "String::is_empty")]
    query: String,
    #[serde(skip_serializing_if = "Vec::is_empty")]
    sources: Vec<String>,
    #[serde(skip_serializing_if = "String::is_empty")]
    category: String,
    #[serde(
        skip_serializing_if = "Vec::is_empty",
        serialize_with = "sorted_languages"
    )]
    languages: Vec<(String, String)>,
    #[serde(skip_serializing_if = "Vec::is_empty")]
    include_tags: Vec<String>,
    #[serde(skip_serializing_if = "Vec::is_empty")]
    exclude_tags: Vec<String>,
    #[serde(skip_serializing_if = "is_default")]
    filter: Filter,
    #[serde(skip_serializing_if = "Option::is_none")]
    single_site_scope: Option<String>,
}

impl Search {
    fn read(row: &Object<'_>) -> Option<Self> {
        Some(Self {
            name: string(row, "name")?,
            query: string(row, "query")?,
            sources: field(row, "sources", Vec::new())?,
            category: string(row, "category")?,
            languages: entries(row, "languages")?
                .into_iter()
                .map(|(key, value)| Some((key, serde_json::from_str(value.get()).ok()?)))
                .collect::<Option<_>>()?,
            include_tags: field(row, "includeTags", Vec::new())?,
            exclude_tags: field(row, "excludeTags", Vec::new())?,
            filter: Filter::read(row)?,
            single_site_scope: field(row, "singleSiteScope", None)?,
        })
    }

    fn filters(&self) -> Option<Value> {
        let mut languages = std::collections::BTreeMap::new();
        for (site, raw) in &self.languages {
            languages.insert(site_id(site)?, language(raw)?);
        }
        let filter = &self.filter;
        let positive = |n| (n > 0).then_some(n);
        let minutes = |sec| positive(sec).map(|n: i32| n.wrapping_add(59) / 60);
        Some(json!({
            "includeTags": self.include_tags,
            "excludeTags": self.exclude_tags,
            "category": nonblank(&filter.category),
            "brand": nonblank(&filter.brand),
            "year": positive(filter.year),
            "month": positive(filter.month),
            "minDurationMinutes": minutes(filter.min_duration_sec),
            "maxDurationMinutes": minutes(filter.max_duration_sec),
            "minPages": positive(filter.min_pages),
            "maxPages": positive(filter.max_pages),
            "minRating": positive(filter.min_rating),
            "siteLanguages": languages
        }))
    }

    fn scope(&self) -> &'static str {
        match trim(self.single_site_scope.as_deref().unwrap_or_default())
            .to_uppercase()
            .as_str()
        {
            "TAG" => "TAG",
            "MODEL" => "AUTHOR",
            "CHARACTER" => "CHARACTER",
            _ => "ALL",
        }
    }
}

pub(super) fn map(
    root: &Object<'_>,
    at: i64,
    out: &mut Payload,
) -> Option<HashMap<String, String>> {
    smart_shelves(root, at, out)?;
    let mut counts = HashMap::new();
    let mut names = HashMap::new();
    out.array("savedSearches", |out| {
        rows(root, "savedSearches", 1000, |_, row| {
            let search = Search::read(&row)?;
            let mut id = string(&row, "id")?;
            if trim(&id).is_empty() {
                id = generated_id("search", &search, &mut counts)?;
            }
            if !valid_id(&id) || names.contains_key(&id) {
                return None;
            }
            let sites = search
                .sources
                .iter()
                .map(|s| site_id(s))
                .collect::<Option<Vec<_>>>()?;
            out.row(&json!({
                "id": id,
                "name": search.name,
                "query": search.query,
                "scope": search.scope(),
                "siteIds": sites,
                "mediaKind": category(&search.category)?,
                "filters": search.filters()?,
                "createdAt": at
            }))?;
            names.insert(id, search.name);
            Some(())
        })
    })?;
    Some(names)
}
