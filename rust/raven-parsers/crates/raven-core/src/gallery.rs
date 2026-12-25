//! Gallery operations accept site-local paths and metadata. Host ownership and
//! request authorization are checked by the Android transport at the call site.
use crate::{put_text, wire::Reader};
mod article;
mod coserslove;
mod coswives;
mod directory;
mod downloads;
mod fields;
mod images;
mod links;
mod listing;
mod paged;
mod rules;
mod wordpress;
mod xxcosplay;

pub fn run(kind: i32, input: &[u8]) -> Option<Vec<u8>> {
    match kind {
        200..=206 => {
            let route = Route::read(kind, Reader(input))?;
            let mut out = Vec::new();
            put_text(&mut out, &route);
            Some(out)
        }
        207 => images::srcset(std::str::from_utf8(input).ok()?),
        208 => images::epic_uuids(std::str::from_utf8(input).ok()?),
        209 => images::coswives(std::str::from_utf8(input).ok()?),
        210 => images::page_table(Reader(input)),
        211 => images::decode_page(std::str::from_utf8(input).ok()?),
        212 => listing::foam_archive(Reader(input)),
        213 => listing::card(Reader(input)),
        214 => listing::listing_pages(Reader(input)),
        215 => listing::content_pages(Reader(input)),
        216 => listing::buondua_sizes(Reader(input)),
        217 => listing::pixibb_players(Reader(input)),
        218 => images::dom_selection(Reader(input)),
        219..=221 | 224 => xxcosplay::parse(kind, std::str::from_utf8(input).ok()?),
        222 => wordpress::feed(Reader(input)),
        223 | 231 | 236 | 261 => wordpress::detail(Reader(input), kind),
        225..=226 => coswives::parse(kind, std::str::from_utf8(input).ok()?),
        227..=230 => paged::parse(kind, Reader(input)),
        232 => directory::route(Reader(input)),
        233 => directory::epic(Reader(input)),
        234 | 235 => paged::pixibb_archive(std::str::from_utf8(input).ok()?, kind == 235),
        237 => fields::index(Reader(input)),
        238 => links::resolve(Reader(input)),
        239 => links::foam_target(Reader(input)),
        240 => downloads::cleanup(Reader(input)),
        241 => downloads::queue(Reader(input)),
        242 => downloads::pages(Reader(input)),
        250 => downloads::snapshot(Reader(input)),
        251 => downloads::move_priority(Reader(input)),
        252 => downloads::reconcile(Reader(input)),
        253 => downloads::repair(Reader(input)),
        260 => article::discussion(std::str::from_utf8(input).ok()?),
        262 => rules::photo(input),
        263 => rules::blockquote(Reader(input)),
        264 => rules::execute(Reader(input)),
        265 => coserslove::cards(std::str::from_utf8(input).ok()?),
        266 => coserslove::album_meta(Reader(input)),
        267 => coserslove::album_link(std::str::from_utf8(input).ok()?),
        _ => None,
    }
}

fn encoded(value: &str) -> String {
    form_urlencoded::byte_serialize(value.as_bytes()).collect()
}

fn segment(value: &str) -> String {
    match value {
        "." => "%2E".into(),
        ".." => "%2E%2E".into(),
        _ => encoded(value).replace('+', "%20"),
    }
}

fn clean_slug(value: &str) -> Option<String> {
    let lower = value.to_lowercase();
    let parts = lower
        .split(|c: char| c.is_whitespace() || "/\\?#%".contains(c))
        .map(|word| word.trim_matches(['.', '-']))
        .flat_map(|part| part.split('-'))
        .filter(|piece| !piece.is_empty())
        .collect::<Vec<_>>()
        .join("-");
    (!parts.is_empty()
        && parts.encode_utf16().count() <= 160
        && !parts.chars().any(char::is_control))
    .then(|| segment(&parts))
}

fn tag(value: &str) -> String {
    let lower = value.to_lowercase();
    let words = lower
        .split(|c: char| c.is_whitespace() || "/\\?#%".contains(c))
        .filter(|word| !word.is_empty())
        .collect::<Vec<_>>()
        .join("-");
    segment(words.trim_matches('-'))
}

struct Route<'a> {
    page: i32,
    scope: &'a str,
    query: &'a str,
    category: &'a str,
    section: &'a str,
    popular: bool,
}

impl Route<'_> {
    fn read(kind: i32, mut r: Reader<'_>) -> Option<String> {
        let request = Route {
            page: r.int()?.max(1),
            scope: r.text()?,
            query: r.text()?,
            category: r.text()?,
            section: r.text()?,
            popular: r.int()? != 0,
        };
        let path = match kind {
            200 => request.wordpress(&mut r),
            201 => request.blocks(&mut r),
            202 => request.epic(),
            203 => request.buondua(r.int()?),
            204 => request.pixibb(),
            205 => request.coswives(),
            206 => request.xxcosplay(),
            _ => None,
        }?;
        r.finish()?;
        path.starts_with('/').then_some(path)
    }

    fn with_page(&self, path: String, key: &str) -> String {
        if self.page == 1 {
            return path;
        }
        let sep = if path.contains('?') { '&' } else { '?' };
        format!("{path}{sep}{key}={}", self.page)
    }

    fn wordpress(&self, r: &mut Reader<'_>) -> Option<String> {
        let search_key = r.text()?;
        let category_key = r.text()?;
        let popular_path = r.text()?;
        let mapped_category = r.text()?;
        let mapped_section = r.text()?;
        let section_category = r.text()?;
        let mut query = String::new();
        let path = if !self.query.is_empty() {
            if self.scope == "TAG" {
                format!("tag/{}", tag(self.query))
            } else {
                query = format!("?{search_key}={}", segment(self.query));
                String::new()
            }
        } else if !self.category.is_empty() {
            if !mapped_category.is_empty() {
                mapped_category.to_owned()
            } else if !category_key.is_empty() && self.category.bytes().all(|b| b.is_ascii_digit())
            {
                query = format!("?{category_key}={}", self.category);
                String::new()
            } else {
                format!("category/{}", segment(self.category))
            }
        } else if (self.section == "popular" || self.popular) && !popular_path.is_empty() {
            popular_path.to_owned()
        } else if !matches!(self.section, "" | "latest") {
            if !mapped_section.is_empty() {
                mapped_section.to_owned()
            } else if !section_category.trim().is_empty() {
                format!("category/{}", segment(section_category))
            } else {
                String::new()
            }
        } else {
            String::new()
        };
        let path = path.trim_matches('/');
        let mut url = String::from("/");
        if !path.is_empty() {
            url.push_str(path);
            url.push('/');
        }
        if self.page > 1 {
            url.push_str(&format!("page/{}/", self.page));
        }
        url.push_str(&query);
        Some(url)
    }

    fn blocks(&self, r: &mut Reader<'_>) -> Option<String> {
        let key = r.text()?;
        let popular = r.text()?;
        let category = r.text()?;
        let search = r.text()?;
        let path = if self.scope == "TAG" && !self.query.is_empty() {
            format!("/tag/{}", tag(self.query))
        } else if !self.query.is_empty() {
            let term = self
                .query
                .split(['/', '\\', '?', '#'])
                .filter(|s| !s.is_empty())
                .collect::<Vec<_>>()
                .join(" ");
            let mut path = format!("{search}{}", segment(term.trim()));
            if self.page > 1 {
                path.push_str(&format!("/page/{}", self.page));
            }
            return Some(path);
        } else if !self.category.is_empty() {
            format!("{category}{}", segment(self.category))
        } else if self.section == "popular" || self.popular {
            popular.to_owned()
        } else if !matches!(self.section, "" | "latest") {
            format!("{category}{}", segment(self.section))
        } else {
            "/".to_owned()
        };
        Some(self.with_page(path, key))
    }

    fn epic(&self) -> Option<String> {
        fn numeric(value: &str) -> Option<&str> {
            (!value.is_empty()
                && !value.starts_with('0')
                && value.bytes().all(|c| c.is_ascii_digit()))
            .then_some(value)
        }
        let cat = self.category;
        let page = self.page;
        let raw = if self.query.is_empty() {
            cat
        } else {
            self.query
        };
        let search = || format!("/en/cosers/{page}?coserName={}", segment(self.query));
        Some(if self.scope == "AUTHOR" {
            if let Some(id) = numeric(raw) {
                format!("/en/coser/{id}/{page}")
            } else if !self.query.is_empty() {
                search()
            } else {
                return None;
            }
        } else if self.section == "coser" && !cat.is_empty() {
            format!("/en/coser/{}/{page}", numeric(cat)?)
        } else if let Some(id) = cat.strip_prefix("coser:") {
            format!("/en/coser/{}/{page}", numeric(id.trim())?)
        } else if self.scope == "CHARACTER" {
            numeric(raw).map_or_else(
                || format!("/en/characters/{page}"),
                |id| format!("/en/character/{id}"),
            )
        } else if self.section == "character" && !cat.is_empty() {
            format!("/en/character/{}", numeric(cat)?)
        } else if let Some(id) = cat.strip_prefix("character:") {
            format!("/en/character/{}", numeric(id.trim())?)
        } else if let Some(id) = cat
            .strip_prefix("series:")
            .or_else(|| self.section.strip_prefix("series:"))
        {
            format!("/en/parody/{}", numeric(id.trim())?)
        } else if [cat, self.section].contains(&"parodies") {
            "/en/parodies".to_owned()
        } else if [cat, self.section].contains(&"characters") {
            format!("/en/characters/{page}")
        } else if !self.query.is_empty() {
            search()
        } else if [cat, self.section].contains(&"cosers") {
            format!("/en/cosers/{page}")
        } else {
            format!("/en/cosplays/{page}")
        })
    }

    fn buondua(&self, size: i32) -> Option<String> {
        let path = match (self.scope, self.query, self.section) {
            ("TAG", term, _) => format!("/tag/{}", clean_slug(term)?),
            ("ALL", "", "hot") => "/hot".to_owned(),
            ("ALL", "", "latest") => "/".to_owned(),
            ("ALL", term, _) if !term.is_empty() => format!("/?search={}", encoded(term)),
            _ => return None,
        };
        if self.page == 1 {
            return Some(path);
        }
        let offset = i64::from(self.page - 1) * i64::from(size);
        let sep = if path.contains('?') { '&' } else { '?' };
        Some(format!("{path}{sep}start={offset}"))
    }

    fn pixibb(&self) -> Option<String> {
        let page = if self.page > 1 {
            format!("page/{}/", self.page)
        } else {
            String::new()
        };
        Some(match self.scope {
            "TAG" => format!("/tag/{}/{page}", clean_slug(self.query)?),
            "AUTHOR" => format!("/model/{}/{page}", clean_slug(self.query)?),
            "ALL" if !self.query.is_empty() => format!("/{page}?s={}", encoded(self.query)),
            "ALL" if matches!(self.section, "home" | "albums" | "videos") => {
                format!("/{}/{page}", self.section)
            }
            _ => return None,
        })
    }

    fn coswives(&self) -> Option<String> {
        let path = match self.scope {
            "AUTHOR" => format!("/cosplayer/{}", clean_slug(self.query)?),
            "CHARACTER" => format!("/character/{}", clean_slug(self.query)?),
            "TAG" if !self.query.is_empty() => format!("/?tag={}", encoded(self.query)),
            "ALL" if !self.query.is_empty() => format!("/?q={}", encoded(self.query)),
            "ALL" if self.section == "popular" || self.popular => "/popular".to_owned(),
            "ALL" if matches!(self.section, "" | "latest") => "/".to_owned(),
            _ => return None,
        };
        Some(self.with_page(path, "page"))
    }

    fn xxcosplay(&self) -> Option<String> {
        let slug = self.category;
        let path = if !self.query.is_empty() {
            format!("/search?q={}", encoded(self.query))
        } else if self.section == "latest" && slug.is_empty() {
            "/".to_owned()
        } else if matches!(self.section, "artists" | "tags")
            && !slug.trim().is_empty()
            && !matches!(slug, "." | "..")
            && !slug
                .chars()
                .any(|c| matches!(c, '/' | '\\') || c.is_control())
        {
            format!("/{}/{}", self.section, segment(slug))
        } else {
            return None;
        };
        Some(self.with_page(path, "page"))
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::put_int;

    fn feed(kind: i32, scope: &str, query: &str, category: &str, section: &str) -> Option<String> {
        let mut data = Vec::new();
        put_int(&mut data, 3);
        for field in [scope, query, category, section] {
            put_text(&mut data, field);
        }
        put_int(&mut data, 0);
        match kind {
            200 => {
                for item in ["s", "cat", "/hot/", "", "", ""] {
                    put_text(&mut data, item);
                }
            }
            201 => {
                for item in ["query-3-page", "/pages/popular", "/pages/", "/search/"] {
                    put_text(&mut data, item);
                }
            }
            203 => put_int(&mut data, 20),
            _ => {}
        }
        let out = run(kind, &data)?;
        Some(Reader(&out).text()?.to_owned())
    }

    #[test]
    fn gallery_site_routing() {
        for (kind, scope, query, category, section, expected) in [
            (200, "TAG", "A/B C", "", "", "/tag/a-b-c/page/3/"),
            (200, "ALL", "", "58", "", "/page/3/?cat=58"),
            (201, "ALL", "A/B C", "", "", "/search/A%20B%20C/page/3"),
            (
                202,
                "AUTHOR",
                "abc ?",
                "",
                "",
                "/en/cosers/3?coserName=abc%20%3F",
            ),
            (202, "ALL", "", "series:58", "", "/en/parody/58"),
            (203, "ALL", "A B", "", "", "/?search=A+B&start=40"),
            (204, "AUTHOR", "A B", "", "", "/model/a-b/page/3/"),
            (205, "TAG", "B + C", "", "", "/?tag=B+%2B+C&page=3"),
            (
                206,
                "ALL",
                "",
                "Unit 1",
                "artists",
                "/artists/Unit%201?page=3",
            ),
        ] {
            assert_eq!(
                feed(kind, scope, query, category, section).as_deref(),
                Some(expected)
            );
        }
        assert!(feed(202, "ALL", "", "series:0", "").is_none());
        assert!(feed(206, "ALL", "", "..", "tags").is_none());
        assert!(run(201, &[0; 4]).is_none());
    }
}
