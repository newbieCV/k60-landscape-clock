package com.codex.k60display;

import android.Manifest;
import android.app.Activity;
import android.content.pm.PackageManager;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.location.Location;
import android.location.LocationListener;
import android.location.LocationManager;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Rect;
import android.graphics.Shader;
import android.os.BatteryManager;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.MotionEvent;
import android.view.View;
import android.view.Window;
import android.view.WindowManager;

import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.net.HttpURLConnection;
import java.net.URL;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.TimeZone;

public class K60DisplayActivity extends Activity {
    private static final int LOCATION_PERMISSION_REQUEST = 6004;

    private DisplayView displayView;
    private final Handler handler = new Handler(Looper.getMainLooper());

    private final Runnable minuteTick = new Runnable() {
        @Override
        public void run() {
            if (displayView != null) {
                displayView.invalidate();
            }
            long nextSecond = 1000L - (System.currentTimeMillis() % 1000L);
            handler.postDelayed(this, Math.max(250L, nextSecond));
        }
    };

    private final BroadcastReceiver batteryReceiver = new BroadcastReceiver() {
        @Override
        public void onReceive(Context context, Intent intent) {
            if (displayView == null) {
                return;
            }
            int level = intent.getIntExtra(BatteryManager.EXTRA_LEVEL, -1);
            int scale = intent.getIntExtra(BatteryManager.EXTRA_SCALE, 100);
            int status = intent.getIntExtra(BatteryManager.EXTRA_STATUS, BatteryManager.BATTERY_STATUS_UNKNOWN);
            boolean charging = status == BatteryManager.BATTERY_STATUS_CHARGING
                    || status == BatteryManager.BATTERY_STATUS_FULL;
            if (level >= 0 && scale > 0) {
                displayView.setBattery(Math.round(level * 100f / scale), charging);
            }
        }
    };

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        configureWindow();
        displayView = new DisplayView(this, new Runnable() {
            @Override
            public void run() {
                requestLocationIfNeeded();
            }
        });
        setContentView(displayView);
        registerReceiver(batteryReceiver, new IntentFilter(Intent.ACTION_BATTERY_CHANGED));
    }

    @Override
    protected void onResume() {
        super.onResume();
        hideSystemUi();
        minuteTick.run();
        displayView.forceNextWeatherRefresh();
        requestLocationIfNeeded();
        displayView.fetchWeather();
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, String[] permissions, int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        if (requestCode == LOCATION_PERMISSION_REQUEST) {
            requestLocationIfNeeded();
        }
    }

    @Override
    protected void onPause() {
        super.onPause();
        handler.removeCallbacks(minuteTick);
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        unregisterReceiver(batteryReceiver);
        handler.removeCallbacks(minuteTick);
    }

    private void configureWindow() {
        requestWindowFeature(Window.FEATURE_NO_TITLE);
        Window window = getWindow();
        window.setFlags(WindowManager.LayoutParams.FLAG_FULLSCREEN, WindowManager.LayoutParams.FLAG_FULLSCREEN);
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);

        WindowManager.LayoutParams attributes = window.getAttributes();
        attributes.screenBrightness = WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE;
        window.setAttributes(attributes);
    }

    private void hideSystemUi() {
        getWindow().getDecorView().setSystemUiVisibility(
                View.SYSTEM_UI_FLAG_FULLSCREEN
                        | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
                        | View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
                        | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
                        | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
                        | View.SYSTEM_UI_FLAG_LAYOUT_STABLE);
    }

    private boolean hasLocationPermission() {
        return checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED
                || checkSelfPermission(Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED;
    }

    private void requestLocationIfNeeded() {
        if (!hasLocationPermission()) {
            displayView.setLocationStatus("等待定位权限");
            requestPermissions(new String[]{
                    Manifest.permission.ACCESS_FINE_LOCATION,
                    Manifest.permission.ACCESS_COARSE_LOCATION
            }, LOCATION_PERMISSION_REQUEST);
            return;
        }

        try {
            LocationManager locationManager = (LocationManager) getSystemService(Context.LOCATION_SERVICE);
            if (locationManager == null) {
                displayView.setLocationStatus("定位不可用");
                return;
            }

            Location best = bestLastKnownLocation(locationManager);
            if (best != null) {
                applyLocation(best);
            }

            String provider = locationManager.isProviderEnabled(LocationManager.NETWORK_PROVIDER)
                    ? LocationManager.NETWORK_PROVIDER
                    : LocationManager.GPS_PROVIDER;
            locationManager.requestSingleUpdate(provider, new LocationListener() {
                @Override
                public void onLocationChanged(Location location) {
                    applyLocation(location);
                }

                @Override
                public void onProviderDisabled(String provider) {
                    displayView.setLocationStatus("定位未开启");
                }

                @Override
                public void onProviderEnabled(String provider) {
                }

                @Override
                public void onStatusChanged(String provider, int status, Bundle extras) {
                }
            }, Looper.getMainLooper());
        } catch (SecurityException ignored) {
            displayView.setLocationStatus("等待定位权限");
        } catch (Exception ignored) {
            displayView.setLocationStatus("定位不可用");
        }
    }

    private Location bestLastKnownLocation(LocationManager locationManager) {
        Location best = null;
        String[] providers = new String[]{
                LocationManager.NETWORK_PROVIDER,
                LocationManager.GPS_PROVIDER,
                LocationManager.PASSIVE_PROVIDER
        };
        for (String provider : providers) {
            try {
                Location location = locationManager.getLastKnownLocation(provider);
                if (location != null && (best == null || location.getTime() > best.getTime())) {
                    best = location;
                }
            } catch (Exception ignored) {
            }
        }
        return best;
    }

    private void applyLocation(final Location location) {
        displayView.setLocation(location.getLatitude(), location.getLongitude(), "定位中");
    }

    private static final class DisplayView extends View {
        private static final String AMAP_KEY = "YOUR_AMAP_KEY_HERE";
        private static final long WEATHER_REFRESH_MS = 15L * 60L * 1000L;
        private static final long WEATHER_TIMEOUT_MS = 24L * 1000L;
        private static final long LOCATION_REFRESH_TIMEOUT_MS = 45L * 1000L;

        private final Handler handler = new Handler(Looper.getMainLooper());
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Rect bounds = new Rect();
        private final Runnable locationRefreshAction;
        private final TimeZone timeZone = TimeZone.getTimeZone("Asia/Shanghai");
        private final Map<Integer, String> weatherNames = new HashMap<>();

        private int battery = 0;
        private boolean charging = false;
        private Weather weather = Weather.loading();
        private long lastWeatherAt = 0L;
        private boolean weatherLoading = false;
        private int weatherRequestId = 0;
        private int locationStatusId = 0;
        private boolean hasLocation = false;
        private double latitude = 0D;
        private double longitude = 0D;
        private String adcode = "";
        private String locationLabel = "等待定位";
        private String lastSuccessfulLocationLabel = "";
        private boolean locationStale = false;
        private float navLeft = -1f;
        private float navTop = -1f;
        private float navRight = -1f;
        private float navBottom = -1f;
        private float weatherIconLeft = -1f;
        private float weatherIconTop = -1f;
        private float weatherIconRight = -1f;
        private float weatherIconBottom = -1f;

        DisplayView(Context context, Runnable locationRefreshAction) {
            super(context);
            this.locationRefreshAction = locationRefreshAction;
            setKeepScreenOn(true);
            setFocusable(true);
            initWeatherNames();
        }

        void setBattery(int battery, boolean charging) {
            this.battery = battery;
            this.charging = charging;
            invalidate();
        }

        void setLocationStatus(String locationLabel) {
            markLocationFailure(locationLabel);
            locationStatusId++;
            invalidate();
        }

        void setLocation(double latitude, double longitude, String locationLabel) {
            boolean changed = !hasLocation
                    || Math.abs(this.latitude - latitude) > 0.003D
                    || Math.abs(this.longitude - longitude) > 0.003D
                    || "当前位置".equals(this.locationLabel)
                    || "定位中".equals(this.locationLabel);
            this.latitude = latitude;
            this.longitude = longitude;
            this.locationLabel = locationLabel;
            this.locationStale = false;
            this.hasLocation = true;
            locationStatusId++;
            if (changed) {
                lastWeatherAt = 0L;
                fetchWeather();
            }
            invalidate();
        }

        void forceNextWeatherRefresh() {
            lastWeatherAt = 0L;
            weatherLoading = false;
            weatherRequestId++;
        }

        void beginLocationRefresh() {
            locationLabel = "定位中";
            locationStale = false;
            final int statusId = ++locationStatusId;
            lastWeatherAt = 0L;
            weatherLoading = false;
            weatherRequestId++;
            invalidate();
            handler.postDelayed(new Runnable() {
                @Override
                public void run() {
                    if (statusId == locationStatusId && "定位中".equals(locationLabel)) {
                        markLocationFailure("定位更新超时");
                        invalidate();
                    }
                }
            }, LOCATION_REFRESH_TIMEOUT_MS);
            if (locationRefreshAction != null) {
                locationRefreshAction.run();
            }
        }

        void beginWeatherRefresh() {
            lastWeatherAt = 0L;
            weatherLoading = false;
            weatherRequestId++;
            if (hasLocation) {
                fetchWeather();
            } else {
                beginLocationRefresh();
            }
        }

        void fetchWeather() {
            if (!hasLocation) {
                return;
            }
            long now = System.currentTimeMillis();
            if (weatherLoading || now - lastWeatherAt < WEATHER_REFRESH_MS) {
                return;
            }
            weatherLoading = true;
            final int requestId = ++weatherRequestId;
            handler.postDelayed(new Runnable() {
                @Override
                public void run() {
                    if (!weatherLoading || requestId != weatherRequestId) {
                        return;
                    }
                    weatherRequestId++;
                    weather = Weather.offline();
                    if (isTransientLocationLabel(locationLabel)) {
                        markLocationFailure("天气请求超时");
                    }
                    weatherLoading = false;
                    lastWeatherAt = System.currentTimeMillis();
                    invalidate();
                }
            }, WEATHER_TIMEOUT_MS);
            new Thread(new Runnable() {
                @Override
                public void run() {
                    Weather next;
                    String nextLocationLabel = locationLabel;
                    Exception locationException = null;
                    try {
                        JSONObject regeoJson = new JSONObject(fetchText(buildRegeoUrl()));
                        if (!"1".equals(regeoJson.optString("status"))) {
                            throw new IllegalStateException("逆地理 " + regeoJson.optString("infocode"));
                        }
                        JSONObject regeocode = regeoJson.getJSONObject("regeocode");
                        JSONObject address = regeocode.getJSONObject("addressComponent");
                        String province = address.optString("province");
                        String city = firstNonEmpty(address.optString("city"), province);
                        String district = address.optString("district");
                        String nextAdcode = address.optString("adcode");
                        if (!province.isEmpty() && !district.isEmpty()) {
                            nextLocationLabel = compactLocation(province, city, district);
                        } else if (!district.isEmpty()) {
                            nextLocationLabel = district;
                        } else if (!city.isEmpty()) {
                            nextLocationLabel = city;
                        }
                        if (nextAdcode == null || nextAdcode.isEmpty()) {
                            throw new IllegalStateException("逆地理 no adcode");
                        }
                        adcode = nextAdcode;

                        next = fetchAmapWeather(nextAdcode);
                        if (isTransientLocationLabel(nextLocationLabel)) {
                            nextLocationLabel = "定位已更新";
                        }
                    } catch (Exception ignored) {
                        locationException = ignored;
                        try {
                            JSONObject ipJson = new JSONObject(fetchText(buildIpLocationUrl()));
                            if (!"1".equals(ipJson.optString("status"))) {
                                throw new IllegalStateException("IP定位 " + ipJson.optString("infocode"));
                            }
                            String ipAdcode = ipJson.optString("adcode");
                            if (ipAdcode == null || ipAdcode.isEmpty()) {
                                throw new IllegalStateException("IP定位 no adcode");
                            }
                            next = fetchAmapWeather(ipAdcode);
                            nextLocationLabel = compactLocation(
                                    ipJson.optString("province"),
                                    ipJson.optString("city"),
                                    "");
                            if (nextLocationLabel.isEmpty() || "当前位置".equals(nextLocationLabel)) {
                                nextLocationLabel = "IP定位已更新";
                            }
                        } catch (Exception ipIgnored) {
                            next = Weather.offline();
                            if (isTransientLocationLabel(nextLocationLabel)) {
                                nextLocationLabel = compactError("定位失败", locationException);
                            }
                        }
                    }

                    final Weather result = next;
                    final String resultLocationLabel = nextLocationLabel;
                    handler.post(new Runnable() {
                        @Override
                        public void run() {
                            if (requestId != weatherRequestId) {
                                return;
                            }
                            weather = result;
                            if (result.online) {
                                setSuccessfulLocation(resultLocationLabel);
                            } else {
                                markLocationFailure(resultLocationLabel);
                            }
                            locationStatusId++;
                            lastWeatherAt = System.currentTimeMillis();
                            weatherLoading = false;
                            invalidate();
                        }
                    });
                }
            }, "k60-display-weather").start();
        }

        private boolean isTransientLocationLabel(String value) {
            return "当前位置".equals(value) || "定位中".equals(value) || "等待定位".equals(value);
        }

        private void setSuccessfulLocation(String value) {
            locationLabel = value;
            if (!isTransientLocationLabel(value) && value != null && !value.startsWith("定位失败")) {
                lastSuccessfulLocationLabel = value;
            }
            locationStale = false;
        }

        private void markLocationFailure(String failureText) {
            if (lastSuccessfulLocationLabel != null && !lastSuccessfulLocationLabel.isEmpty()) {
                locationLabel = lastSuccessfulLocationLabel;
                locationStale = true;
                return;
            }
            locationLabel = failureText;
            locationStale = true;
        }

        private Weather fetchAmapWeather(String adcode) throws Exception {
            JSONObject weatherJson = new JSONObject(fetchText(buildWeatherUrl(adcode)));
            if (!"1".equals(weatherJson.optString("status"))) {
                throw new IllegalStateException("天气 " + weatherJson.optString("infocode"));
            }
            JSONObject live = weatherJson.getJSONArray("lives").getJSONObject(0);
            String weatherText = live.optString("weather", "天气已更新");
            int weatherCode = mapAmapWeatherCode(weatherText);
            int temperature = parseInt(live.optString("temperature"), 0);
            int humidity = parseInt(live.optString("humidity"), 0);
            int windPower = parseWindPower(live.optString("windpower"));
            return new Weather(
                    weatherCode,
                    temperature,
                    temperature,
                    humidity,
                    windPower,
                    weatherText,
                    "更新 " + format("HH:mm"),
                    true
            );
        }

        private String compactError(String prefix, Exception exception) {
            String message = exception == null ? "" : exception.getMessage();
            if (message == null || message.isEmpty()) {
                message = exception == null ? "未知错误" : exception.getClass().getSimpleName();
            }
            if (message.length() > 18) {
                message = message.substring(0, 18);
            }
            return prefix + ": " + message;
        }

        private String fetchText(String url) throws Exception {
            HttpURLConnection connection = (HttpURLConnection) new URL(url).openConnection();
            connection.setConnectTimeout(5000);
            connection.setReadTimeout(5000);
            connection.setRequestMethod("GET");
            int code = connection.getResponseCode();
            if (code < 200 || code >= 300) {
                throw new IllegalStateException("http " + code);
            }

            BufferedReader reader = new BufferedReader(new InputStreamReader(connection.getInputStream()));
            StringBuilder body = new StringBuilder();
            String line;
            while ((line = reader.readLine()) != null) {
                body.append(line);
            }
            reader.close();
            return body.toString();
        }

        private String buildRegeoUrl() {
            return "https://restapi.amap.com/v3/geocode/regeo"
                    + "?location=" + longitude + "," + latitude
                    + "&extensions=base"
                    + "&key=" + AMAP_KEY;
        }

        private String buildWeatherUrl(String adcode) {
            return "https://restapi.amap.com/v3/weather/weatherInfo"
                    + "?city=" + adcode
                    + "&extensions=base"
                    + "&key=" + AMAP_KEY;
        }

        private String buildIpLocationUrl() {
            return "https://restapi.amap.com/v3/ip"
                    + "?key=" + AMAP_KEY;
        }

        private String firstNonEmpty(String first, String second) {
            if (first != null && !first.isEmpty() && !"[]".equals(first)) {
                return first;
            }
            if (second != null && !second.isEmpty() && !"[]".equals(second)) {
                return second;
            }
            return "";
        }

        private String compactLocation(String province, String city, String district) {
            String result = "";
            if (province != null && !province.isEmpty() && !"[]".equals(province)) {
                result += province;
            }
            if (city != null && !city.isEmpty() && !"[]".equals(city) && !result.endsWith(city)) {
                result += city;
            }
            if (district != null && !district.isEmpty() && !"[]".equals(district) && !result.endsWith(district)) {
                result += district;
            }
            return result.isEmpty() ? "当前位置" : result;
        }

        private int parseInt(String value, int fallback) {
            try {
                return Math.round(Float.parseFloat(value));
            } catch (Exception ignored) {
                return fallback;
            }
        }

        private int parseWindPower(String value) {
            if (value == null || value.isEmpty()) {
                return 0;
            }
            String digits = value.replaceAll("[^0-9]", "");
            if (digits.isEmpty()) {
                return 0;
            }
            return parseInt(digits, 0);
        }

        private int mapAmapWeatherCode(String text) {
            if (text == null) {
                return -1;
            }
            if (text.contains("雷")) {
                return 95;
            }
            if (text.contains("雪") || text.contains("冰") || text.contains("冻")) {
                return 71;
            }
            if (text.contains("雨")) {
                return 61;
            }
            if (text.contains("雾") || text.contains("霾") || text.contains("沙") || text.contains("尘")) {
                return 45;
            }
            if (text.contains("云")) {
                return 2;
            }
            if (text.contains("阴")) {
                return 3;
            }
            if (text.contains("晴")) {
                return 0;
            }
            return -1;
        }

        @Override
        protected void onDraw(Canvas canvas) {
            super.onDraw(canvas);
            fetchWeather();

            int width = getWidth();
            int height = getHeight();
            drawBackground(canvas, width, height);
            drawMinimalLayout(canvas, width, height);
        }

        @Override
        public boolean onTouchEvent(MotionEvent event) {
            if (event.getAction() == MotionEvent.ACTION_UP) {
                performClick();
                if (event.getX() >= navLeft && event.getX() <= navRight
                        && event.getY() >= navTop && event.getY() <= navBottom) {
                    beginLocationRefresh();
                    return true;
                }
                if (event.getX() >= weatherIconLeft && event.getX() <= weatherIconRight
                        && event.getY() >= weatherIconTop && event.getY() <= weatherIconBottom) {
                    beginWeatherRefresh();
                    return true;
                }
                invalidate();
            }
            return true;
        }

        @Override
        public boolean performClick() {
            super.performClick();
            return true;
        }

        private void drawBackground(Canvas canvas, int width, int height) {
            paint.setShader(null);
            paint.setColor(Color.BLACK);
            canvas.drawRect(0, 0, width, height, paint);
        }

        private void drawMinimalLayout(Canvas canvas, int width, int height) {
            drawBlueClock(canvas, width * 0.280f, height * 0.50f, height * 0.425f);
            drawInfoBlocks(canvas, width, height);
        }

        private void drawInfoBlocks(Canvas canvas, int width, int height) {
            float left = width * 0.56f;
            float right = width * 0.93f;
            float top = height * 0.13f;
            float gap = height * 0.045f;
            float dateHeight = height * 0.145f;
            float weatherHeight = height * 0.175f;
            float batteryHeight = height * 0.175f;
            float locationHeight = height * 0.150f;
            float blockRadius = height * 0.045f;

            drawPanelBlock(canvas, left, top, right, top + dateHeight, blockRadius);
            drawCenteredText(canvas, format("M月d日 EEEE"), left, top, right, top + dateHeight,
                    height * 0.058f, Color.rgb(238, 241, 246));

            float weatherTop = top + dateHeight + gap;
            float iconRight = left + width * 0.090f;
            float descLeft = iconRight + width * 0.020f;
            weatherIconLeft = left;
            weatherIconTop = weatherTop;
            weatherIconRight = iconRight;
            weatherIconBottom = weatherTop + weatherHeight;
            drawPanelBlock(canvas, left, weatherTop, iconRight, weatherTop + weatherHeight, blockRadius);
            drawWeatherIcon(canvas, (left + iconRight) / 2f, weatherTop + weatherHeight / 2f,
                    Math.min(iconRight - left, weatherHeight) * 0.27f, weather.code);

            drawPanelBlock(canvas, descLeft, weatherTop, right, weatherTop + weatherHeight, blockRadius);
            String weatherText = weather.online ? weather.summary + "  " + weather.temperature + "°" : "天气离线";
            drawCenteredText(canvas, weatherText,
                    descLeft, weatherTop, right, weatherTop + weatherHeight,
                    height * 0.068f, Color.rgb(238, 241, 246));

            float locationTop = weatherTop + weatherHeight + gap;
            drawPanelBlock(canvas, left, locationTop, right, locationTop + locationHeight, blockRadius);
            float navSize = height * 0.060f;
            int locationColor = locationStale ? Color.rgb(142, 72, 76) : Color.rgb(190, 198, 208);
            drawLocationTextWithIcon(canvas, locationLabel, left, locationTop, right, locationTop + locationHeight,
                    height * 0.058f, locationColor, navSize);

            float batteryTop = locationTop + locationHeight + gap;
            drawPanelBlock(canvas, left, batteryTop, right, batteryTop + batteryHeight, blockRadius);
            String batteryText = charging ? "电量 " + battery + "% 充电中" : "电量 " + battery + "%";
            drawCenteredText(canvas, batteryText, left, batteryTop, right, batteryTop + batteryHeight,
                    height * 0.060f, Color.rgb(210, 216, 224));
        }

        private void drawNavigationIcon(Canvas canvas, float centerX, float centerY, float size, int color) {
            canvas.save();
            canvas.rotate(45f, centerX, centerY);
            paint.setStyle(Paint.Style.FILL);
            paint.setColor(color);
            android.graphics.Path path = new android.graphics.Path();
            path.moveTo(centerX, centerY - size * 0.55f);
            path.lineTo(centerX + size * 0.44f, centerY + size * 0.48f);
            path.lineTo(centerX + size * 0.04f, centerY + size * 0.30f);
            path.lineTo(centerX - size * 0.26f, centerY + size * 0.52f);
            path.close();
            canvas.drawPath(path, paint);
            canvas.restore();
            paint.setStyle(Paint.Style.FILL);
        }

        private void drawPanelBlock(Canvas canvas, float left, float top, float right, float bottom, float radius) {
            paint.setStyle(Paint.Style.FILL);
            paint.setColor(Color.argb(18, 255, 255, 255));
            canvas.drawRoundRect(left, top, right, bottom, radius, radius, paint);
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(1.0f);
            paint.setColor(Color.argb(24, 255, 255, 255));
            canvas.drawRoundRect(left, top, right, bottom, radius, radius, paint);
            paint.setStyle(Paint.Style.FILL);
        }

        private void drawCenteredText(Canvas canvas, String text, float left, float top, float right, float bottom,
                                      float preferredSize, int color) {
            paint.setTypeface(android.graphics.Typeface.create("sans-serif", android.graphics.Typeface.BOLD));
            paint.setTextSize(fitText(text, preferredSize, (right - left) * 0.86f));
            paint.setColor(color);
            paint.getTextBounds(text, 0, text.length(), bounds);
            float x = left + (right - left - paint.measureText(text)) / 2f;
            float y = top + (bottom - top) / 2f - (bounds.top + bounds.bottom) / 2f;
            canvas.drawText(text, x, y, paint);
        }

        private void drawLocationTextWithIcon(Canvas canvas, String text, float left, float top, float right,
                                              float bottom, float preferredSize, int color, float iconSize) {
            paint.setTypeface(android.graphics.Typeface.create("sans-serif", android.graphics.Typeface.BOLD));
            paint.setTextSize(fitText(text, preferredSize, (right - left) * 0.86f - iconSize - preferredSize * 0.5f));
            paint.setColor(color);
            paint.getTextBounds(text, 0, text.length(), bounds);
            float gap = paint.getTextSize() * 0.5f;
            float textWidth = paint.measureText(text);
            float totalWidth = textWidth + gap + iconSize;
            float groupLeft = left + (right - left - totalWidth) / 2f;
            float baseline = top + (bottom - top) / 2f - (bounds.top + bounds.bottom) / 2f;
            canvas.drawText(text, groupLeft, baseline, paint);

            float navCenterX = groupLeft + textWidth + gap + iconSize / 2f;
            float navCenterY = top + (bottom - top) / 2f;
            navLeft = navCenterX - iconSize * 0.85f;
            navTop = navCenterY - iconSize * 0.85f;
            navRight = navCenterX + iconSize * 0.85f;
            navBottom = navCenterY + iconSize * 0.85f;
            drawNavigationIcon(canvas, navCenterX, navCenterY, iconSize, color);
        }

        private void drawWeatherIcon(Canvas canvas, float centerX, float centerY, float radius, int code) {
            if (isRain(code)) {
                drawCloud(canvas, centerX, centerY - radius * 0.12f, radius, Color.rgb(178, 196, 214));
                drawRain(canvas, centerX, centerY + radius * 0.34f, radius);
                return;
            }
            if (isSnow(code)) {
                drawCloud(canvas, centerX, centerY - radius * 0.10f, radius, Color.rgb(205, 216, 228));
                drawSnow(canvas, centerX, centerY + radius * 0.38f, radius);
                return;
            }
            if (isThunder(code)) {
                drawCloud(canvas, centerX, centerY - radius * 0.12f, radius, Color.rgb(170, 182, 196));
                drawLightning(canvas, centerX, centerY + radius * 0.32f, radius);
                return;
            }
            if (isFog(code)) {
                drawFog(canvas, centerX, centerY, radius);
                return;
            }
            if (isCloudy(code)) {
                drawSun(canvas, centerX - radius * 0.30f, centerY - radius * 0.26f, radius * 0.58f);
                drawCloud(canvas, centerX + radius * 0.10f, centerY + radius * 0.10f, radius * 0.86f,
                        Color.rgb(222, 229, 237));
                return;
            }
            drawSun(canvas, centerX, centerY, radius);
        }

        private void drawSun(Canvas canvas, float centerX, float centerY, float radius) {
            paint.setStyle(Paint.Style.FILL);
            paint.setColor(Color.rgb(255, 203, 92));
            canvas.drawCircle(centerX, centerY, radius * 0.62f, paint);

            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeCap(Paint.Cap.ROUND);
            paint.setStrokeWidth(radius * 0.10f);
            paint.setColor(Color.rgb(255, 203, 92));
            for (int i = 0; i < 12; i++) {
                double angle = Math.toRadians(i * 30);
                float inner = radius * 0.82f;
                float outer = radius * 1.08f;
                canvas.drawLine(
                        centerX + (float) Math.cos(angle) * inner,
                        centerY + (float) Math.sin(angle) * inner,
                        centerX + (float) Math.cos(angle) * outer,
                        centerY + (float) Math.sin(angle) * outer,
                        paint);
            }
            paint.setStyle(Paint.Style.FILL);
            paint.setStrokeCap(Paint.Cap.BUTT);
        }

        private void drawCloud(Canvas canvas, float centerX, float centerY, float radius, int color) {
            paint.setStyle(Paint.Style.FILL);
            paint.setColor(color);
            canvas.drawCircle(centerX - radius * 0.34f, centerY + radius * 0.06f, radius * 0.34f, paint);
            canvas.drawCircle(centerX, centerY - radius * 0.10f, radius * 0.44f, paint);
            canvas.drawCircle(centerX + radius * 0.36f, centerY + radius * 0.08f, radius * 0.32f, paint);
            canvas.drawRoundRect(centerX - radius * 0.66f, centerY, centerX + radius * 0.68f,
                    centerY + radius * 0.34f, radius * 0.17f, radius * 0.17f, paint);
        }

        private void drawRain(Canvas canvas, float centerX, float centerY, float radius) {
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeCap(Paint.Cap.ROUND);
            paint.setStrokeWidth(radius * 0.11f);
            paint.setColor(Color.rgb(103, 169, 235));
            for (int i = -1; i <= 1; i++) {
                float x = centerX + i * radius * 0.33f;
                canvas.drawLine(x + radius * 0.10f, centerY - radius * 0.10f,
                        x - radius * 0.08f, centerY + radius * 0.30f, paint);
            }
            paint.setStyle(Paint.Style.FILL);
            paint.setStrokeCap(Paint.Cap.BUTT);
        }

        private void drawSnow(Canvas canvas, float centerX, float centerY, float radius) {
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeCap(Paint.Cap.ROUND);
            paint.setStrokeWidth(radius * 0.07f);
            paint.setColor(Color.rgb(220, 238, 255));
            for (int i = -1; i <= 1; i++) {
                float x = centerX + i * radius * 0.34f;
                float r = radius * 0.16f;
                canvas.drawLine(x - r, centerY, x + r, centerY, paint);
                canvas.drawLine(x, centerY - r, x, centerY + r, paint);
                canvas.drawLine(x - r * 0.7f, centerY - r * 0.7f, x + r * 0.7f, centerY + r * 0.7f, paint);
                canvas.drawLine(x - r * 0.7f, centerY + r * 0.7f, x + r * 0.7f, centerY - r * 0.7f, paint);
            }
            paint.setStyle(Paint.Style.FILL);
            paint.setStrokeCap(Paint.Cap.BUTT);
        }

        private void drawLightning(Canvas canvas, float centerX, float centerY, float radius) {
            paint.setStyle(Paint.Style.FILL);
            paint.setColor(Color.rgb(255, 213, 78));
            android.graphics.Path path = new android.graphics.Path();
            path.moveTo(centerX + radius * 0.05f, centerY - radius * 0.38f);
            path.lineTo(centerX - radius * 0.22f, centerY + radius * 0.08f);
            path.lineTo(centerX + radius * 0.02f, centerY + radius * 0.08f);
            path.lineTo(centerX - radius * 0.12f, centerY + radius * 0.48f);
            path.lineTo(centerX + radius * 0.32f, centerY - radius * 0.04f);
            path.lineTo(centerX + radius * 0.08f, centerY - radius * 0.04f);
            path.close();
            canvas.drawPath(path, paint);
        }

        private void drawFog(Canvas canvas, float centerX, float centerY, float radius) {
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeCap(Paint.Cap.ROUND);
            paint.setStrokeWidth(radius * 0.10f);
            paint.setColor(Color.rgb(185, 195, 205));
            for (int i = -2; i <= 2; i++) {
                float y = centerY + i * radius * 0.24f;
                canvas.drawLine(centerX - radius * 0.70f, y, centerX + radius * 0.70f, y, paint);
            }
            paint.setStyle(Paint.Style.FILL);
            paint.setStrokeCap(Paint.Cap.BUTT);
        }

        private boolean isCloudy(int code) {
            return code == 1 || code == 2 || code == 3;
        }

        private boolean isFog(int code) {
            return code == 45 || code == 48;
        }

        private boolean isRain(int code) {
            return (code >= 51 && code <= 67) || (code >= 80 && code <= 82);
        }

        private boolean isSnow(int code) {
            return (code >= 71 && code <= 77) || code == 85 || code == 86;
        }

        private boolean isThunder(int code) {
            return code == 95 || code == 96 || code == 99;
        }

        private void drawBlueClock(Canvas canvas, float centerX, float centerY, float radius) {
            int hour = Integer.parseInt(format("H"));
            int minute = Integer.parseInt(format("m"));
            int second = Integer.parseInt(format("s"));

            paint.setStrokeCap(Paint.Cap.ROUND);
            for (int i = 0; i < 60; i++) {
                double angle = Math.toRadians(i * 6 - 90);
                boolean major = i % 5 == 0;
                float outer = radius * 0.96f;
                float inner = radius * (major ? 0.895f : 0.910f);
                paint.setStrokeWidth(major ? radius * 0.024f : radius * 0.012f);
                paint.setColor(major ? Color.argb(210, 238, 241, 246) : Color.argb(110, 154, 162, 174));
                canvas.drawLine(
                        centerX + (float) Math.cos(angle) * inner,
                        centerY + (float) Math.sin(angle) * inner,
                        centerX + (float) Math.cos(angle) * outer,
                        centerY + (float) Math.sin(angle) * outer,
                        paint);
            }

            paint.setStyle(Paint.Style.FILL);
            paint.setTypeface(android.graphics.Typeface.create("sans-serif", android.graphics.Typeface.BOLD));
            paint.setTextSize(radius * 0.162f);
            paint.setColor(Color.argb(220, 230, 234, 240));
            for (int i = 1; i <= 12; i++) {
                double angle = Math.toRadians(i * 30 - 90);
                String number = String.valueOf(i);
                paint.getTextBounds(number, 0, number.length(), bounds);
                float numberGap = 2f;
                float numberHalfSize = Math.max(paint.measureText(number) / 2f, (bounds.bottom - bounds.top) / 2f);
                float numberRadius = radius * 0.795f - numberHalfSize - numberGap;
                float x = centerX + (float) Math.cos(angle) * numberRadius - paint.measureText(number) / 2f;
                float y = centerY + (float) Math.sin(angle) * numberRadius - (bounds.top + bounds.bottom) / 2f;
                canvas.drawText(number, x, y, paint);
            }

            double minuteAngle = Math.toRadians(minute * 6 - 90);
            double hourAngle = Math.toRadians(((hour % 12) + minute / 60f) * 30 - 90);
            double secondAngle = Math.toRadians(second * 6 - 90);

            paint.setStrokeWidth(radius * 0.032f);
            paint.setColor(Color.rgb(245, 247, 252));
            canvas.drawLine(centerX, centerY,
                    centerX + (float) Math.cos(hourAngle) * radius * 0.49f,
                    centerY + (float) Math.sin(hourAngle) * radius * 0.49f,
                    paint);

            paint.setStrokeWidth(radius * 0.044f);
            paint.setColor(Color.rgb(245, 247, 252));
            canvas.drawLine(centerX, centerY,
                    centerX + (float) Math.cos(minuteAngle) * radius * 0.84f,
                    centerY + (float) Math.sin(minuteAngle) * radius * 0.84f,
                    paint);

            paint.setStyle(Paint.Style.FILL);
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(radius * 0.012f);
            paint.setColor(Color.rgb(255, 139, 43));
            canvas.drawLine(
                    centerX - (float) Math.cos(secondAngle) * radius * 0.12f,
                    centerY - (float) Math.sin(secondAngle) * radius * 0.12f,
                    centerX + (float) Math.cos(secondAngle) * radius * 0.94f,
                    centerY + (float) Math.sin(secondAngle) * radius * 0.94f,
                    paint);

            paint.setStyle(Paint.Style.FILL);
            paint.setColor(Color.rgb(255, 139, 43));
            canvas.drawCircle(centerX, centerY, radius * 0.038f, paint);
            paint.setStrokeCap(Paint.Cap.BUTT);
        }

        private String format(String pattern) {
            SimpleDateFormat formatter = new SimpleDateFormat(pattern, Locale.CHINA);
            formatter.setTimeZone(timeZone);
            return formatter.format(new Date());
        }

        private float fitText(String text, float preferredSize, float maxWidth) {
            paint.setTextSize(preferredSize);
            while (paint.measureText(text) > maxWidth && preferredSize > 12f) {
                preferredSize *= 0.94f;
                paint.setTextSize(preferredSize);
            }
            paint.getTextBounds(text, 0, text.length(), bounds);
            return preferredSize;
        }

        private void initWeatherNames() {
            weatherNames.put(0, "晴朗");
            weatherNames.put(1, "大部晴朗");
            weatherNames.put(2, "局部多云");
            weatherNames.put(3, "阴");
            weatherNames.put(45, "有雾");
            weatherNames.put(48, "雾凇");
            weatherNames.put(51, "小毛毛雨");
            weatherNames.put(53, "毛毛雨");
            weatherNames.put(55, "较强毛毛雨");
            weatherNames.put(61, "小雨");
            weatherNames.put(63, "中雨");
            weatherNames.put(65, "大雨");
            weatherNames.put(71, "小雪");
            weatherNames.put(73, "中雪");
            weatherNames.put(75, "大雪");
            weatherNames.put(80, "阵雨");
            weatherNames.put(81, "较强阵雨");
            weatherNames.put(82, "强阵雨");
            weatherNames.put(85, "阵雪");
            weatherNames.put(86, "强阵雪");
            weatherNames.put(95, "雷雨");
            weatherNames.put(96, "雷雨伴冰雹");
            weatherNames.put(99, "雷雨伴冰雹");
        }
    }

    private static final class Weather {
        final int code;
        final int temperature;
        final int feelsLike;
        final int humidity;
        final int wind;
        final String summary;
        final String updatedAt;
        final boolean online;

        Weather(int code, int temperature, int feelsLike, int humidity, int wind,
                String summary, String updatedAt, boolean online) {
            this.code = code;
            this.temperature = temperature;
            this.feelsLike = feelsLike;
            this.humidity = humidity;
            this.wind = wind;
            this.summary = summary;
            this.updatedAt = updatedAt;
            this.online = online;
        }

        static Weather loading() {
            return new Weather(-1, 0, 0, 0, 0, "正在获取天气", "准备更新", false);
        }

        static Weather offline() {
            return new Weather(-1, 0, 0, 0, 0, "天气暂时离线", "检查网络", false);
        }
    }
}
