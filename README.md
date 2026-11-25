# APK.1 安装器

轻量安卓安装器，专治 QQ / 微信把 APK 改名成 `xxx.apk.1` 导致无法安装的问题。
零依赖（无 AndroidX、无第三方库）、无任何网络权限，成品 APK 仅约 **33 KB**。

| 项目 | 值 |
|---|---|
| 包名 | `dev.jq.apk1installer` |
| 最低系统 | Android 5.0（API 21） |
| 目标 SDK | 35 |
| 权限 | 仅 `REQUEST_INSTALL_PACKAGES` |
| 签名 | `release.jks`（口令 `android`，首次构建自动生成） |

## 使用方法（三种入口）

1. **QQ / 微信内打开**（推荐）：聊天里点开 `.apk.1` 文件 →「用其他应用打开 / 选择其他应用」→ 选 **APK.1 安装器** → 点「安 装」。
2. **系统分享**：文件的分享菜单里选本应用。
3. **应用内选择**：打开本应用 →「选择 .apk.1 文件」→ 在文件管理器里找到文件（QQ 默认接收目录一般在 `内部存储/Android/data/com.tencent.mobileqq/` 下，也可先用 QQ 的“保存到手机”存到 Download 再选）。

**首次安装会提示「安装未知应用」权限**（Android 8+ 的系统要求，所有非商店安装器都有这一步）：点「去开启」→ 在系统设置里允许本应用 → 返回再点一次「安 装」即可。

支持 `.apk.1`、`.apk.2`、`.apk.12`……以及普通 `.apk`。非 APK 文件会被 ZIP 魔数校验拦下并提示，不会唤起安装器。

## 工作原理

1. 把来源文件（`content://` 或 `file://`）复制到应用私有缓存 `cacheDir/installs/`，文件名自动去掉尾部 `.数字` 并补 `.apk`；
2. 校验 ZIP 魔数（`PK`）确认是 APK；
3. 通过自写的 `InstallFileProvider` 以 `application/vnd.android.package-archive` 类型发出 `ACTION_VIEW`，唤起系统包安装器；
4. 缓存副本保留 1 小时后自动清理（避免安装中途被删）。

> 注：为可靠出现在 QQ 的「用其他应用打开」选择器中（QQ 上报的 MIME 不确定），应用注册了 `*/*` 的 VIEW 过滤器，因此它会出现在所有文件的"打开方式"里——这是同类安装器的通行做法，非 APK 文件会被自动拦下。

## 从源码构建

要求：JDK 17+、Android SDK（build-tools ≥ 34、platforms/android-35+）。无需 Gradle / Android Studio。

```bash
cd apk1-installer
bash build.sh          # Git Bash / MSYS2 环境下运行
```

产物：`dist/APK1Installer.apk`（已对齐并签名）。脚本会自动：

生成图标 PNG → `aapt2 compile/link` → `javac` → `d8` → `zipalign` → `keytool` 生成密钥库 → `apksigner` 签名 → 校验输出。

安装到手机（USB 调试已开启）：

```bash
adb install -r dist/APK1Installer.apk
```

## 改名 / 改包名

- 应用名：`res/values/strings.xml` 的 `app_name`；
- 包名：`AndroidManifest.xml` 的 `package`、`src/` 目录结构、`MainActivity.java` 与 `InstallFileProvider.java` 的 `package` 声明、Provider 的 `authorities`（两处字符串）、`build.sh` 无需改动；
- 版本号：`build.sh` 里的 `VCODE` / `VNAME`。

改完重新 `bash build.sh` 即可。

## 注意事项

- **`release.jks` 是升级身份**：同一密钥库签的新版本才能覆盖安装旧版本，请勿删除或泄露（口令 `android`，介意可自行更换）。该文件已被 `.gitignore` 排除，不会提交到仓库。
- 本应用声明了零网络权限，任何版本都不可能联网，文件只在本机缓存目录中转。
- 微信部分版本对 APK 传输限制更严（可能直接拒收或强制改名 `.apk.1`），处理方式与 QQ 相同。
