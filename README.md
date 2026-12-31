# 青柴工具箱（GuangMu / ToolBox）

青柴工具箱（应用包名 `com.guangmu.duo`）是一款面向日常办公、文件整理与离线语音场景的 Android 原生工具箱。项目使用 Kotlin + Jetpack Compose + COUI 17.0.3 构建，采用单 Activity 架构，最低支持 Android 12（API 31），当前版本 `1.8.2`。

## 功能概览

- **MultiTTS 离线朗读**：支持导入微软离线语音包，提供角色朗读规则、背景音乐、系统 TTS 引擎接入，可供第三方应用调用。
- **文件查重**：扫描本地重复文件，支持独立白名单管理、主题色筛选按钮、扫描开关状态持久化；开启“扫描指定文件夹”但未选择路径时自动回退全盘扫描；可借助 Shizuku（免 Root）将 `/sdcard/Android/data` 纳入扫描与文件操作。
- **大文件清理**：与查重复用扫描能力，按文件大小从高到低排序，支持 1 MB～500 MB 阈值下拉筛选、独立白名单，以及“添加此文件 / 添加此文件所属文件夹”快捷入白名单；批量写入白名单时显示加载弹窗。
- **YouTube 下载（独立可选模块）**：主 APK 不再内置 Python/FFmpeg/yt-dlp 大包，首次使用或可在「设置 → 功能模块」按需下载模块（约 50 MB）到应用私有目录；支持离线/在线下载与下载记录管理，记录页封面位于标题左侧并中线对齐，选择模式悬浮操作栏不遮挡列表。
- **局域网抓包**：通过系统 VPN 服务进行局域网诊断抓包并导出 PCAP。
- **NFC 墨水屏画框**：编辑内容并通过 NFC 写入兼容的墨水屏设备。
- **LED 设备工具**：局域网发现与协议控制。
- **数据导入导出**：一键备份与恢复应用配置、语音包及记录，便于换机迁移。
- **界面材质**：顶栏统一启用 COUI 原生渐进模糊；按钮与底部悬浮操作区采用 COUI 17.0.3 原生模糊材质，悬浮操作栏背后不再保留不透明底色条。

## 技术栈

| 项目 | 版本 / 说明 |
| --- | --- |
| 语言 | Kotlin |
| UI | Jetpack Compose + COUI 17.0.3 |
| 构建 | Gradle 9.6.0 / AGP 9.4.1 / Kotlin Compose 插件 2.4.20 |
| JDK | 25（Gradle daemon toolchain） |
| Android SDK | compileSdk / targetSdk 37（minor 2），minSdk 31 |
| ABI | arm64-v8a |
| 离线 TTS | 微软嵌入式 Speech SDK（`app/libs/mtts-sdk-nodesugar.jar` + `jniLibs`） |
| 去糖运行时 | `app/libs/desugar_runtime.dex`（打包阶段作为 `classesN.dex` 注入） |

## 仓库结构

```text
app/
├── libs/                         # 本地 JAR 与待注入的去糖运行时 dex
├── proguard-rules.pro            # R8 规则（保留 JNI、微软 TTS、COUI 反射成员）
└── src/main/
    ├── java/                     # Kotlin / Java 源码
    ├── jniLibs/arm64-v8a/        # 离线 TTS 原生库与 YouTube 微型启动器
    ├── assets/                   # 模板等轻量资源
    └── res/                      # 图标与主题资源
.github/workflows/release.yml     # GitHub Actions：R8 release 构建、签名与产物上传
```

## 在 GitHub Actions 构建 R8 Release APK

仓库已配置 `.github/workflows/release.yml`，会在以下时机自动构建：

- 在 Actions 页面手动触发 `Build R8 Release`（`workflow_dispatch`）；
- 推送 `v*` 形式的 git tag。

构建流程会：

1. 安装 Android SDK `platforms;android-37.2` 与 `build-tools;37.0.0`；
2. 使用 JDK 25 执行 `./gradlew :app:assembleRelease`（开启 R8 裁剪、优化，关闭重命名以保护 JNI 与反射）；
3. 将 `app/libs/desugar_runtime.dex` 作为下一个可用的 `classesN.dex` 注入 APK；
4. 使用 `zipalign -f -p 4` 对齐，再用仓库 Secret 中的原 debug 证书签名并校验；
5. 上传产物 `QingChaiToolBox_v<versionName>_r8_release.apk` 及 SHA-256。

### 必需的仓库 Secrets

| Secret | 说明 |
| --- | --- |
| `ANDROID_KEYSTORE_BASE64` | 原签名 keystore 的 Base64 文本（保持与历史版本相同的证书，才能覆盖安装） |
| `ANDROID_KEYSTORE_PASSWORD` | keystore 密码 |
| `ANDROID_KEY_ALIAS` | 密钥别名 |
| `ANDROID_KEY_PASSWORD` | 密钥密码 |

> 证书 SHA-256：`FE:02:21:87:23:BE:D9:39:84:B3:F2:17:CA:41:E5:F5:55:04:93:CE:DB:FA:6D:57:B9:A5:12:57:4C:F8:EF:25`。
> 更换签名会导致无法覆盖安装旧版本，因此 release 沿用原证书。

## 本地构建说明

本地构建需要 JDK 25、Android SDK Platform 37.2、Build Tools 37.0.0，并配置 `ANDROID_HOME` / `JAVA_HOME`。示例：

```bash
export JAVA_HOME=/path/to/jdk-25
export ANDROID_HOME=/path/to/android-sdk
export ANDROID_SDK_ROOT="$ANDROID_HOME"
./gradlew :app:assembleRelease --no-daemon --stacktrace
```

本地生成的 `app-release-unsigned.apk` 仍需执行与 CI 相同的步骤：注入 `app/libs/desugar_runtime.dex`、`zipalign`、`apksigner sign`。

## 第三方组件与许可说明

- 本项目源码采用 [MIT License](LICENSE)。
- `app/libs/mtts-sdk-nodesugar.jar`、`app/libs/lzo-core-1.0.6.jar` 以及 `app/src/main/jniLibs/` 中的原生库为项目集成所需的第三方二进制组件，其版权与许可归各自权利人所有，不在 MIT License 覆盖范围内。
- YouTube 下载模块（Python 运行时、FFmpeg、yt-dlp）通过 GitHub Releases 按需分发，相关组件遵循各自许可。
- COUI 组件库来自 [ItosEO/COUI-Kit](https://github.com/ItosEO/COUI-Kit)，遵循其对应许可。

请在分发或商用前自行确认上述第三方组件的许可条款。