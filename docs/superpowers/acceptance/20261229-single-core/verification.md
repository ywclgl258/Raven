# 5.8 · Android 统一 Rust 入口

[共享核心](../../../../rust/crates/raven-ffi/Cargo.toml)在 Android 链接平台 JNI 与 SQLite。应用、隔离服务和独立包均使用 `libraven_core.so`。桌面 JVM 的平台工具仍可独立编译解析器。Wasmi 处理平台基础包，Wasmtime 处理站点 WASM 组件，保留 32 位 Pulley 和 WASI p2。

[ARM64 记录](native.json)覆盖原两库的 371 个 JNI、UniFFI 与 FFI 导出名称，其中 35 个是 JNI 接口，合并后未丢失。比较使用同一 zlib 参数，原 13,649,265 字节，合并后 10,074,884 字节，不代表最终 APK 大小。项目方已确认不再以压缩体积为目标。

[原生构建任务](../../../../shared/core-bridge/build.gradle.kts)将 cargo-ndk 的中间产物与 APK 使用目录分离，避免重复带入解析库。Release 仍独立生成 ARM64 库，设备指标仅可在指定 Debug 配置中启用。未打包或发布正式 APK。

[独立包](build.json)在 [API 37 ARM64 平板](tablet.json)仅运行一次。首次 JNI 启动校验通过，39 个站点插件全部完成加载、描述符核对与离线 ping。随后 Hitomi 隐藏站访问返回筛选参数错误，整项判定为失败。后续修复将可见性检查移至 browse_page、plugin_search 和 directory_page 的参数解析前，保留原断言，未重复执行本用例。测试后移除独立包，原有安装摘要和屏幕状态保持不变。
