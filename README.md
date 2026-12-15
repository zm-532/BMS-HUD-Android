# BMS-HUD Android

BMS-HUD 是一款用 Kotlin 和 Jetpack Compose 编写的 Android 骑行仪表。通过低功耗蓝牙同时连接电池保护板和控制器，显示电芯电压、温度、功率、转速与骑行数据。支持横竖屏看板、GPS 测速、轨迹回看和骑行记录导入导出。

## 设备支持

- 电池保护板包含蚂蚁、极空、达锂、彦阳、嘉佰达、明唐、保锂安、华集源、天能，另支持蓝宝、峰锐和陆行计量器。
- 控制器包含 APT、AUSI、远驱、顿恩、智科、凌博、蓝德、蓝石、大泰、雁鑫、速牛、小号、美蒂斯、格锐特调和晶汇。

不同固件的蓝牙通道和数据格式可能不同。反馈兼容性问题时，请附上设备型号、Android 版本、复现步骤和脱敏后的协议诊断。请去掉密码、设备地址和骑行轨迹。

## 本地运行

使用 JDK 17 或 21、Android SDK 35，在 Android Studio 打开仓库根目录。最低运行版本为 Android 8.0（API 26）。首次构建需要下载 Gradle 和依赖。

Windows PowerShell

```powershell
.\gradlew.bat :app:testDebugUnitTest :app:assembleDebug
```

macOS 和 Linux

```sh
./gradlew :app:testDebugUnitTest :app:assembleDebug
```

调试包生成在 `app/build/outputs/apk/debug/app-debug.apk`。使用真机测试蓝牙，按系统提示授予附近设备、定位和通知权限。

## 地图和签名

调试构建无需正式签名或地图密钥。使用腾讯地图和定位服务时，将 `secrets.properties.example` 复制为根目录的 `secrets.properties`，填入与自己的包名和签名匹配的密钥。

构建正式包时，将自己的签名文件放在根目录，命名为 `bms-hud-release.jks`。默认别名为 `bms-hud`，可在 `app/build.gradle.kts` 中修改。填写签名密码后运行 `./gradlew :app:assembleRelease`，Windows 使用 `.\gradlew.bat :app:assembleRelease`。请勿提交密钥、证书或本地配置。

## 许可证

项目原创代码使用 [MIT 许可证](LICENSE)。第三方依赖和工具适用各自的许可证。
