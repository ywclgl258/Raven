//! Site and playback source selection shared by the Android JNI and multiplatform UniFFI hosts.
pub mod stream;
use std::collections::HashSet;

#[derive(Debug, PartialEq)]
pub struct Navigation<'a> {
    pub visible: Vec<&'a str>,
    pub selected: Option<&'a str>,
    /// Anonymous preconnect may only warm an explicit startup or last-used site.
    pub warm: Option<&'a str>,
}

/// The host supplies its active registry in display order. A visible session selection wins
/// during a settings refresh. The one-shot startup preference applies only on initial entry.
pub fn plan<'a>(
    registry: impl IntoIterator<Item = &'a str>,
    hidden: impl Fn(&str) -> bool,
    incognito: impl Fn(&str) -> bool,
    startup: &str,
    last: &str,
    current: Option<&str>,
) -> Navigation<'a> {
    let mut seen = HashSet::new();
    let visible: Vec<_> = registry
        .into_iter()
        .filter(|id| !id.is_empty() && !hidden(id) && seen.insert(*id))
        .collect();
    let available = |id: &str| visible.iter().copied().find(|site| *site == id);
    let initial = available(startup).or_else(|| available(last));
    let selected = current
        .and_then(available)
        .or(initial)
        .or_else(|| visible.first().copied());
    Navigation {
        visible,
        selected,
        warm: initial.filter(|id| !incognito(id)),
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn preserve_registry_order_and_session_without_warming_a_hidden_or_private_site() {
        for (preferred, last, current, selected, warm) in [
            ("b", "a", None, Some("b"), None),
            ("hidden", "a", None, Some("a"), Some("a")),
            ("b", "a", Some("a"), Some("a"), None),
            ("b", "a", Some("hidden"), Some("b"), None),
            ("absent", "hidden", None, Some("c"), None),
            ("", "", None, Some("c"), None),
        ] {
            let result = plan(
                ["hidden", "c", "a", "b", "a"],
                |id| id == "hidden",
                |id| id == "b",
                preferred,
                last,
                current,
            );
            assert_eq!(result.visible, ["c", "a", "b"]);
            assert_eq!((result.selected, result.warm), (selected, warm));
        }
    }

    #[test]
    fn empty_or_fully_hidden_registry_has_no_implicit_fallback() {
        for registry in [vec![], vec!["a", "b"]] {
            let result = plan(registry, |_| true, |_| false, "a", "b", Some("b"));
            assert!(result.visible.is_empty());
            assert_eq!((result.selected, result.warm), (None, None));
        }
    }
}
