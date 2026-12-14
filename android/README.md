# 打卡提醒助手（Android）

一台安卓手机上的**个人考勤提醒工具**：到点提醒缺卡，需要打卡时在两步流程里拍照留证，
并由用户本人在官方 BYD App 内完成打卡。

## 合规边界（设计上不可关闭）

- **不代打卡**：本应用不调用任何考勤提交/写入接口，不上传打卡数据。
- **不伪造定位**：只读系统真实经纬度；厂区中心与半径仅用于本地距离判断，不改写设备位置、不使用 Mock Provider、不地图选点。
- **手动触发**：打卡动作由用户在官方 BYD App 内点击完成。

## 功能

- 缺卡提醒：闪屏 / 震动 / 闪光 / 响铃 / 背光 / 横幅 / 模拟来电等多种方式，锁屏全屏弹页。
- 节假日跳过：法定节假日与周末跳过，调休补班日照常提醒。
- 打卡时间来源：无障碍识别，或账号密码登录后只读查询今日打卡记录。
- 打卡两步流程：
  1. 拍照页：真实相机取景、人脸构图提示，照片原图保存本机相册；
  2. 定位页：读取系统真实定位、本地厂区距离判断、时间窗口判断，手动打开官方 App 打卡。
- 打卡页截图留证：用户授权后截取真实屏幕，右下角叠加时间水印，本地保存。

## 目录结构

```
android/
  AndroidManifest.xml
  build.py / build.bat     # 命令行构建脚本
  smoke_test.py            # 构建产物冒烟自检
  publish_pgyer.py         # 可选：上传到蒲公英（凭据走环境变量）
  java/com/byd/reminder/   # Java 源码
  res/                     # Android 资源
```

## 构建

需要 Android SDK（build-tools 34.0.0、platform android-34）与 JDK 21。
构建脚本默认从 `D:\Codex\打卡\android-sdk` 读取工具链，可按本机路径调整 `SDK`/`JAVA` 常量。

签名密钥不随仓库提供。构建前设置环境变量：

```bash
BYD_KEYSTORE=/path/to/your.jks
BYD_KEYSTORE_PASS=your_password
python build.py
```

上传蒲公英（可选）：

```bash
PGYER_API_KEY=... PGYER_APP_KEY=... python publish_pgyer.py --verify-only
```

## 隐私

账号密码、token、厂区配置等仅存本机 SharedPreferences；诊断日志只写本地，不上传。
