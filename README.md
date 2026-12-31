# 2FA 验证器 (2FA Authenticator)，安卓两步验证app，TOTP验证器，代替google身份验证器

极简安卓两步验证客户端，纯 Java 手写，无 AndroidX，APK 约 300KB。

A minimal Android TOTP/HOTP authenticator, pure Java, no AndroidX. APK ~300KB.
![安卓2FA验证器，替代google验证器，极简](https://raw.githubusercontent.com/fangenhui520/2FA-Authenticator/main/IMG_20261230_182834.jpg)
![安卓2FA验证器，替代google验证器，TOTP](https://raw.githubusercontent.com/fangenhui520/2FA-Authenticator/main/IMG_20261230_182853.jpg)

直接下载使用：https://raw.githubusercontent.com/fangenhui520/2FA-Authenticator/main/2fa-%E9%AA%8C%E8%AF%81%E5%99%A8-1.0.apk
## 功能 / Features

- TOTP / HOTP 验证码，点按复制，七彩渐变倒计时进度条，蓝色验证码数字
- 添加方式：手动输入密钥、粘贴 otpauth:// 链接、扫码添加
- 导入 Google Authenticator 迁移二维码（otpauth-migration://，手写 protobuf 解析）
- 备份/导入 JSON，可选密码加密（AES-GCM + PBKDF2）
- 密钥用 Android Keystore AES-GCM 加密存本地
- 在线校时（NTP / HTTPS Date），网络权限仅用于校时
- 长按拖动排序、长按选中后顶部菜单修改/删除
- 全面屏适配，中文界面

## 构建 / Build

需要 JDK 17 + Android SDK（platform-34、build-tools 34）。设置 `JAVA_HOME`、`ANDROID_HOME`，
准备自己的签名 keystore（`KEYSTORE` 环境变量，默认 `./debug.keystore`），运行 `./build.sh`。
也可以把 `app/` 源码导入 Android Studio 新建工程编译（需把 `libs/zxing-core.jar` 加为依赖）。

包名 `com.logan.auth2fa`，minSdk 26，targetSdk 34。

## 依赖 / Dependencies

- `libs/zxing-core.jar` — ZXing core 3.5.3（Apache License 2.0），仅用于二维码解码

## 结构 / Structure

- `app/src/com/logan/auth2fa/MainActivity.java` — 全部逻辑
- `app/src/com/logan/auth2fa/ScanActivity.java` — 扫码页
- `app/AndroidManifest.xml`
