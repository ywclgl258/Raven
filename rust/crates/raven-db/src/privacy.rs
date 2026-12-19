use std::collections::HashSet;
use std::sync::Mutex;

/// Tracks hidden sites and shelves and enforces visibility outside restore scopes.
#[derive(Debug, Default, Clone)]
pub struct PrivateLibraryAccess {
    sites: HashSet<String>,
    shelves: HashSet<String>,
    restore_depth: usize,
}

impl PrivateLibraryAccess {
    pub fn new() -> Self {
        Self::default()
    }

    pub fn set_hidden_sites(&mut self, sites: impl IntoIterator<Item = String>) {
        self.sites = sites.into_iter().collect();
    }

    pub fn add_hidden_site(&mut self, site_id: &str) {
        self.sites.insert(site_id.to_string());
    }

    pub fn remove_hidden_site(&mut self, site_id: &str) {
        self.sites.remove(site_id);
    }

    pub fn set_hidden_shelves(&mut self, shelves: impl IntoIterator<Item = String>) {
        self.shelves = shelves.into_iter().collect();
    }

    pub fn add_hidden_shelf(&mut self, shelf_id: &str) {
        self.shelves.insert(shelf_id.to_string());
    }

    pub fn remove_hidden_shelf(&mut self, shelf_id: &str) {
        self.shelves.remove(shelf_id);
    }

    pub fn hidden_sites(&self) -> &HashSet<String> {
        &self.sites
    }

    pub fn hidden_shelves(&self) -> &HashSet<String> {
        &self.shelves
    }

    pub fn is_restoring(&self) -> bool {
        self.restore_depth > 0
    }

    pub fn restore_depth(&self) -> usize {
        self.restore_depth
    }

    pub fn allows_site(&self, site_id: &str) -> bool {
        self.is_restoring() || !self.sites.contains(site_id)
    }

    pub fn allows_shelf(&self, shelf_id: &str) -> bool {
        self.is_restoring() || !self.shelves.contains(shelf_id)
    }

    pub fn filter_sites<T>(&self, items: Vec<T>, site_of: impl Fn(&T) -> &str) -> Vec<T> {
        if self.is_restoring() || self.sites.is_empty() {
            return items;
        }
        items
            .into_iter()
            .filter(|item| !self.sites.contains(site_of(item)))
            .collect()
    }

    pub fn filter_shelves<T>(&self, items: Vec<T>, shelf_of: impl Fn(&T) -> &str) -> Vec<T> {
        if self.is_restoring() || self.shelves.is_empty() {
            return items;
        }
        items
            .into_iter()
            .filter(|item| !self.shelves.contains(shelf_of(item)))
            .collect()
    }

    pub(crate) fn enter_restore(&mut self) {
        self.restore_depth = self.restore_depth.saturating_add(1);
    }

    pub(crate) fn exit_restore(&mut self) {
        self.restore_depth = self.restore_depth.saturating_sub(1);
    }
}

/// RAII guard that increments `restore_depth` on entry and decrements it on drop,
/// ensuring private library filtering is always restored even on early return or panic.
pub struct RestoreScopeGuard<'a> {
    privacy: &'a Mutex<PrivateLibraryAccess>,
}

impl<'a> RestoreScopeGuard<'a> {
    pub(crate) fn enter(privacy: &'a Mutex<PrivateLibraryAccess>) -> Self {
        let mut guard = privacy.lock().unwrap_or_else(|e| e.into_inner());
        guard.enter_restore();
        drop(guard);
        Self { privacy }
    }
}

impl Drop for RestoreScopeGuard<'_> {
    fn drop(&mut self) {
        let mut guard = self.privacy.lock().unwrap_or_else(|e| e.into_inner());
        guard.exit_restore();
    }
}
