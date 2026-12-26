use std::collections::HashSet;

/// Unified write guard mirroring v1 global + per-site incognito policy.
#[derive(Debug, Default, Clone)]
pub struct IncognitoPolicy {
    global_enabled: bool,
    per_site: HashSet<String>,
}

impl IncognitoPolicy {
    pub fn new() -> Self {
        Self::default()
    }

    pub fn set_global(&mut self, enabled: bool) {
        self.global_enabled = enabled;
    }

    pub fn is_global(&self) -> bool {
        self.global_enabled
    }

    pub fn set_site(&mut self, site_id: &str, enabled: bool) {
        if enabled {
            self.per_site.insert(site_id.to_string());
        } else {
            self.per_site.remove(site_id);
        }
    }

    pub fn is_site_enabled(&self, site_id: &str) -> bool {
        self.per_site.contains(site_id)
    }

    pub fn is_incognito(&self, site_id: &str) -> bool {
        self.global_enabled || self.per_site.contains(site_id)
    }

    /// Returns `true` if a write for `site_id` must be suppressed.
    /// Explicit undo/restore operations pass `bypass_incognito = true`.
    pub fn should_block_write(&self, site_id: &str, bypass_incognito: bool) -> bool {
        !bypass_incognito && self.is_incognito(site_id)
    }
}
