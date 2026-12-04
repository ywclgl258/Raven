# 备份导出在 Activity 重建后的复验

基线为 `af321264`。设备为独立的 `browse34` 模拟器，Android 14 / API 34。应用为 `com.raven.app.debug`。

## 超时发生的位置

在 720×1600 px、320 dpi 下，`RavenDocumentPickerTest.backupCompletesWhenHostIsRecreatedWithSystemSaveDialogOpen` 选中系统「保存」、重建 MainActivity 并通过旧实例已销毁的断言，随后在第 59 行等待成功横幅 45 秒超时。Downloads 目录已出现对应文件，大小为 0。

用临时探针记录回调条件，系统选择器交回了非空 URI，新页面仍有机主访问权限，已输入的导出密码仍满足条件。导出器在写文件之前校验数据，返回 `BackupValidationException`，原因是观看记录的作品域名 `example.invalid` 不属于 Iwara。探针仅记录条件和校验类别，未进入交付提交。

在独立测试机上查到 3 条名为 `Offline playback fixture` 的旧测试记录，每条作品 ID 均与 URL 中的随机 UUID 相同。只清除这 3 条记录，使用相同数据环境和选择器重跑，用例用时 10.448 秒，生成 1,933 字节的 RVNBK02 文件。该文件通过 AES-GCM 认证并可解码为 schema 1 的 Raven 备份。

## 测试隔离

完成下载卡测试原先给 Iwara 的作品地址填入了一个模拟 MP4 地址。在返回下载页后，播放器的停止和 ViewModel 销毁仍会触发异步进度写入，可能晚于测试清理自己的历史行。现在作品使用该站格式的随机作品地址，视频字节仍来自测试 APK 内的 MP4 并以下载键写入正式 Media3 缓存。测试为该站临时开启无痕，在播放器销毁后恢复原设置并清理当前夹具。

代码改动限于设备测试。原备份和站点域名校验代码与基线相同。`BackupValidatorTest` 的 11 项测试通过，其中包括拒绝跨站作品域名。全仓静态红线通过。

## 修复后实测

| 设备及顺序 | 结果 |
| --- | --- |
| 720×1600 px、280 dpi，CI runtime 完整顺序 | 完成卡播放在前，系统保存框重建在后。全部 48 项通过，160.091 秒。结束后查询 `watch_progress`，离线播放夹具残留 0 行。 |
| 720×1600 px、320 dpi，开启飞行模式并关闭 Wi-Fi，连续运行完成卡与导出重建 | 两项通过，21.053 秒。观看历史夹具仍为 0 行。生成的 `raven-backup-20261204-0514.rvnbk` 为 2,251 字节，也通过认证解密，SHA-256 为 `9c7137cdc6a4f356b118ebd72c2d95d7d0f8cf755db9c5afce6733b6ca3b96e6`。 |

CI 顺序实际导出的 `raven-backup-20261204-0512.rvnbk` 为 2,251 字节，SHA-256 为 `3205fbb5c5ab4a00fab7fddc05d388b8f5b7055d1aee5207f651271f25810a4d`。从设备直接读回文件，识别 RVNBK02，并用用例自己的口令执行 Argon2id 派生与 AES-GCM 认证解密。解出的 JSON 包含观看进度、阅读进度和收藏数组，schemaVersion 为 1，appVersion 为 0.9.14-debug。

## 复跑命令

在已安装相同 Debug 应用和测试 APK 的独立设备上，将下列设备号替换为实际序列号。CI 的 runtime 分组在一次 instrumentation 中运行，能保留前置测试和真实的执行顺序。

```powershell
$device = 'emulator-5592'
$runner = 'com.raven.app.debug.test/androidx.test.runner.AndroidJUnitRunner'
adb -s $device shell wm size 720x1600
adb -s $device shell wm density 280
adb -s $device shell am instrument -w -e notClass com.raven.app.RavenSmokeAndroidTest -e timeout_msec 180000 $runner
```

单独核对前置测试和备份时可使用以下筛选。文件内容可在应用的「本地导入」中选回，输入该设备用例的测试口令，点「解密并预览」。

```powershell
$pair = 'com.raven.app.CompletedDownloadPlaybackAndroidTest,com.raven.app.RavenDocumentPickerTest#backupCompletesWhenHostIsRecreatedWithSystemSaveDialogOpen'
adb -s $device shell am instrument -w -e class $pair $runner
```
