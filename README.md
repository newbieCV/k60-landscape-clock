# 横屏时钟

一个给闲置 Android 手机做横屏桌面时钟的小应用。当前主要面向 Redmi K60 / HyperOS 使用场景，但实现是普通原生 Android `Activity + Canvas`，没有 WebView 和第三方依赖。

## 功能

- 横屏全屏显示，保持屏幕常亮
- 左侧模拟时钟，包含刻度、数字、时针、分针、橙色秒针
- 右侧显示日期、天气、温度、电量和定位
- 使用高德接口获取天气与逆地理定位
- 点击天气图标区域可刷新天气
- 点击定位旁导航图标可刷新定位
- 定位失败时保留上一次成功定位并使用暗红色提示

## 目录

```text
app/src/main/AndroidManifest.xml
app/src/main/java/com/codex/k60display/K60DisplayActivity.java
app/src/main/res/
build.sh
```

## 构建

需要本机已安装 Android SDK Build Tools，并设置 `ANDROID_HOME` 或使用默认路径：

```bash
./build.sh
```

构建成功后 APK 输出到：

```text
dist/landscape-clock.apk
```

## 高德 API Key

源码不会提交个人 API Key。首次使用前，请把下面文件里的占位符替换成你自己的高德 Web 服务 Key：

```text
app/src/main/java/com/codex/k60display/K60DisplayActivity.java
```

找到：

```java
private static final String AMAP_KEY = "YOUR_AMAP_KEY_HERE";
```

替换为：

```java
private static final String AMAP_KEY = "你的高德Key";
```

需要开启的高德服务能力：

- Web 服务 API
- 天气查询
- 逆地理编码
- IP 定位
