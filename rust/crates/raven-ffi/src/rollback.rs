use super::CoreFfiError;
use raven_db::{RavenDb, RollbackChange, RollbackInspection};
use std::sync::Arc;

#[derive(uniffi::Record)]
pub struct FfiRollbackChange {
    pub table: String,
    pub added: u64,
    pub updated: u64,
    pub removed: u64,
}

impl From<&RollbackChange> for FfiRollbackChange {
    fn from(change: &RollbackChange) -> Self {
        Self {
            table: change.table.clone(),
            added: change.added,
            updated: change.updated,
            removed: change.removed,
        }
    }
}

#[derive(uniffi::Record)]
pub struct FfiRollbackComparison {
    pub table: String,
    pub only_v20: u64,
    pub only_v21: u64,
    pub same_result: u64,
    pub different_writes: u64,
    pub delete_vs_write: u64,
    pub different_baselines: u64,
}

/// Retains both writer gates. Close before opening either engine again.
#[derive(uniffi::Object)]
pub struct FfiRollbackInspection {
    report: RollbackInspection,
}

#[uniffi::export]
impl FfiRollbackInspection {
    pub fn shared_comparisons(&self) -> Vec<FfiRollbackComparison> {
        self.report
            .shared
            .iter()
            .map(|row| FfiRollbackComparison {
                table: row.table.clone(),
                only_v20: row.only_v20,
                only_v21: row.only_v21,
                same_result: row.same_result,
                different_writes: row.different_writes,
                delete_vs_write: row.delete_vs_write,
                different_baselines: row.different_baselines,
            })
            .collect()
    }

    pub fn v20_changes(&self) -> Vec<FfiRollbackChange> {
        self.report.v20.iter().map(Into::into).collect()
    }

    pub fn v21_changes(&self) -> Vec<FfiRollbackChange> {
        self.report.v21.iter().map(Into::into).collect()
    }
}

#[uniffi::export]
pub fn inspect_v20_rollback(
    source_path: String,
    destination_path: String,
) -> Result<Arc<FfiRollbackInspection>, CoreFfiError> {
    let report = RavenDb::inspect_v20_rollback(source_path.as_ref(), destination_path.as_ref())?;
    Ok(Arc::new(FfiRollbackInspection { report }))
}
