use crate::{library::local_path, CoreFfiError, FfiFavoriteRecord, RavenCoreEngine};
use raven_media_utils::{
    local_book::{DocumentChild, DocumentSource, LocalBook},
    MAX_ARCHIVE_ENTRIES,
};
use std::{fs::File, io, sync::Arc};
use url::Url;

#[derive(uniffi::Record)]
pub struct FfiDocumentChild {
    pub id: String,
    pub name: String,
    pub size: Option<u64>,
}

#[derive(uniffi::Record)]
pub struct FfiDocumentInfo {
    pub name: String,
    pub children: Option<Vec<FfiDocumentChild>>,
}

/// Only the platform picker may call persist_read. Opens of stored records never acquire access.
#[uniffi::export(callback_interface)]
pub trait FfiDocumentPort: Send + Sync {
    fn persist_read(&self, uri: String) -> Result<bool, CoreFfiError>;
    fn release_read(&self, uri: String) -> Result<(), CoreFfiError>;
    fn has_read(&self, uri: String) -> Result<bool, CoreFfiError>;
    fn describe(&self, uri: String, limit: u32) -> Result<FfiDocumentInfo, CoreFfiError>;
    /// Transfers ownership of one new, read-only descriptor from ParcelFileDescriptor.detachFd.
    fn detach_read(&self, uri: String, child_id: Option<String>) -> Result<i32, CoreFfiError>;
}

struct Document {
    port: Arc<dyn FfiDocumentPort>,
    uri: String,
}

impl DocumentSource for Document {
    fn can_read(&self) -> bool {
        self.port.has_read(self.uri.clone()).unwrap_or(false)
    }

    #[cfg(target_os = "android")]
    fn open(&self, child: Option<&str>) -> io::Result<File> {
        use std::os::fd::FromRawFd;
        let fd = self
            .port
            .detach_read(self.uri.clone(), child.map(str::to_owned))
            .map_err(|_| io::Error::from(io::ErrorKind::PermissionDenied))?;
        if fd < 0 {
            return Err(io::Error::from(io::ErrorKind::InvalidInput));
        }
        // SAFETY: the installed Android port transfers a fresh descriptor via detachFd().
        // No Kotlin wrapper retains ownership. File closes it on all return paths.
        Ok(unsafe { File::from_raw_fd(fd) })
    }

    #[cfg(not(target_os = "android"))]
    fn open(&self, _: Option<&str>) -> io::Result<File> {
        Err(io::ErrorKind::Unsupported.into())
    }
}

fn invalid(detail: &str) -> CoreFfiError {
    CoreFfiError::InvalidInput {
        detail: detail.into(),
    }
}
fn access() -> CoreFfiError {
    invalid("文档授权已失效或文件不可用，请重新选择文件或文件夹")
}

impl RavenCoreEngine {
    fn document(&self, raw: &str) -> Result<Document, CoreFfiError> {
        let uri = Url::parse(raw).map_err(|_| access())?;
        if uri.scheme() != "content"
            || !uri.has_host()
            || !uri.username().is_empty()
            || uri.password().is_some()
            || uri.query().is_some()
            || uri.fragment().is_some()
        {
            return Err(access());
        }
        Ok(Document {
            port: self.documents.get().cloned().ok_or_else(access)?,
            uri: raw.to_string(),
        })
    }

    pub(crate) fn open_book(&self, raw: &str) -> Result<(LocalBook, String), CoreFfiError> {
        let (book, name) = if raw.starts_with("content:") {
            let source = self.document(raw)?;
            if !source.can_read() {
                return Err(access());
            }
            let info = source
                .port
                .describe(raw.into(), MAX_ARCHIVE_ENTRIES as u32)?;
            let children = info.children.map(|items| {
                items
                    .into_iter()
                    .map(|item| DocumentChild {
                        id: item.id,
                        name: item.name,
                        size: item.size,
                    })
                    .collect()
            });
            (
                LocalBook::open_document(Box::new(source), &info.name, children),
                info.name,
            )
        } else {
            let path = local_path(raw)?;
            let name = path
                .file_name()
                .and_then(|s| s.to_str())
                .unwrap_or_default()
                .to_owned();
            (LocalBook::open(&path), name)
        };
        let book = book.map_err(|_| invalid("无法打开图集，请检查文件格式和访问权限"))?;
        book.read_page(0).map_err(|_| invalid("无法读取图集首页"))?;
        Ok((book, name))
    }

    pub(crate) fn remove_local_book(&self, id: &str) -> Result<(), CoreFfiError> {
        let _guard = self
            .local_changes
            .lock()
            .map_err(|_| invalid("无法修改本地收藏"))?;
        let (_, release) = self.db.delete_favorite_and_link("local", "COMIC", id)?;
        if let Some(raw) = release {
            if raven_plugin_host::kit::sha256_hex(&raw) == id && raw.starts_with("content:") {
                self.document(&raw)?.port.release_read(raw)?;
            }
        }
        Ok(())
    }
}

#[uniffi::export]
impl RavenCoreEngine {
    pub fn set_document_port(&self, port: Box<dyn FfiDocumentPort>) -> Result<(), CoreFfiError> {
        self.documents
            .set(Arc::from(port))
            .map_err(|_| invalid("文档访问已初始化"))
    }

    pub fn import_local_book(&self, location: String) -> Result<FfiFavoriteRecord, CoreFfiError> {
        let _guard = self
            .local_changes
            .lock()
            .map_err(|_| invalid("无法修改本地收藏"))?;
        let id = raven_plugin_host::kit::sha256_hex(&location);
        if !self.db.reader_visible("local", &id, &id)? {
            return Err(invalid("本地收藏不可用"));
        }
        let acquired = if location.starts_with("content:") {
            let source = self.document(&location)?;
            if source.port.persist_read(location.clone())? {
                Some(source)
            } else {
                None
            }
        } else {
            None
        };
        let result = (|| {
            let (_, title) = self.open_book(&location)?;
            let title = title.trim();
            if title.is_empty()
                || title.chars().any(char::is_control)
                || title.contains(['/', '\\'])
            {
                return Err(invalid("本地图集名称无效"));
            }
            Ok(self
                .db
                .link_local_book(&id, title, &location, acquired.is_some())?
                .into())
        })();
        if let (Err(_), Some(source)) = (&result, acquired) {
            source.port.release_read(location)?;
        }
        result
    }
}
