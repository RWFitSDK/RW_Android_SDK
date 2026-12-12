# RW Android SDK

RWFit Android BLE SDK — 用于智能戒指/手环设备的蓝牙通信开发套件。

RWFit Android BLE SDK — Bluetooth communication SDK for smart ring/band devices.

## 文档 / Documentation

- [中文文档](doc/blesdkandroid_zh.md)
- [English Documentation](doc/blesdkandroid_en.md)

## SDK 接入 / Integration

[下载 AAR / Download AAR](libs/blesdk-rwfit-release_v2_261212.aar) · `RW_SDK_V2_20261212`

将 AAR 复制到 `app/libs/`，在应用模块的 `build.gradle` 中添加以下依赖。OTA 升级无需额外依赖。

Copy the AAR to `app/libs/` and add the following dependency to your app module’s `build.gradle`. OTA updates require no additional dependencies.

```groovy
dependencies {
    implementation files('libs/blesdk-rwfit-release_v2_261212.aar')
}
```

## Demo 展示 / Demo Preview

<p align="center">
  <img src="doc/demo-health-data.jpg" alt="RW Android SDK health data Demo" width="45%" />
  <img src="doc/demo-device-features.jpg" alt="RW Android SDK device features Demo" width="45%" />
</p>

## License

[MIT License](LICENSE)
