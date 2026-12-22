package com.hotspotmaster.app;

import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
import android.content.ActivityNotFoundException;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.content.res.ColorStateList;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.location.LocationManager;
import android.net.TrafficStats;
import android.net.Uri;
import android.net.wifi.SoftApConfiguration;
import android.net.wifi.WifiConfiguration;
import android.net.wifi.WifiManager;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.text.InputType;
import android.view.Gravity;
import android.view.View;
import android.widget.Button;
import android.widget.EditText;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;
import com.google.zxing.BarcodeFormat;
import com.google.zxing.EncodeHintType;
import com.google.zxing.common.BitMatrix;
import com.google.zxing.qrcode.QRCodeWriter;
import com.google.zxing.qrcode.decoder.ErrorCorrectionLevel;
import java.util.EnumMap;
import java.util.Map;

public class MainActivity extends Activity {
  static final String EXTRA_OPEN_TETHER = "open_tether";

  private static final int BG = Color.rgb(8, 13, 24), PANEL = Color.rgb(17, 26, 43), FIELD = Color.rgb(28, 40, 60);
  private static final int BLUE = Color.rgb(39, 199, 255), GREEN = Color.rgb(61, 220, 132);
  private static final int WHITE = Color.WHITE, MUTED = Color.rgb(153, 170, 192), ON_BLUE = Color.rgb(5, 16, 27);
  private static final int WARN = Color.rgb(255, 184, 77);
  private static final long REFRESH_MS = 10_000L;
  private static final int REQ_LOCATION = 41;
  private static final int HS_IDLE = 0, HS_STARTING = 1, HS_ACTIVE = 2, HS_NEED_PERMISSION = 3,
      HS_LOCATION_OFF = 4, HS_ERROR = 5;
  private static final long HOTSPOT_TIMEOUT_MS = 12_000L;

  private final Handler handler = new Handler(Looper.getMainLooper());
  private final Runnable tick = this::refreshLive;
  private final Runnable hotspotTimeout = this::onHotspotTimeout;
  private SharedPreferences sp;
  private float density;
  private EditText ssid, pass, hours, quota;
  private TextView status, stats, limitText;
  private TextView hotspotStatus, hotspotSsidText, hotspotPassText, hotspotPassToggle,
      hotspotHint, hotspotErrorText;
  private ImageView hotspotQr;
  private Button hotspotAction;
  private LinearLayout hotspotPassRow;
  private WifiManager.LocalOnlyHotspotReservation reservation;
  private int hotspotState = HS_IDLE;
  private int hotspotAttempt;
  private boolean autoStartAllowed = true;
  private boolean showHotspotPass;
  private String hotspotSsid, hotspotPass, hotspotError, lastHotspotQrData;

  @Override protected void onCreate(Bundle b) {
    super.onCreate(b);
    density = getResources().getDisplayMetrics().density;
    sp = Core.sp(this);
    build();
    if (b == null) {
      boolean openTether = getIntent() != null && getIntent().getBooleanExtra(EXTRA_OPEN_TETHER, false);
      if (openTether) {
        autoStartAllowed = false;
        handleIntent(getIntent());
      } else {
        autoStartOnLaunch();
      }
    }
  }

  @Override public void onRequestPermissionsResult(int requestCode, String[] permissions, int[] grantResults) {
    super.onRequestPermissionsResult(requestCode, permissions, grantResults);
    if (requestCode != REQ_LOCATION) return;
    if (hasLocationPermission()) {
      startHotspotFlow();
    } else {
      hotspotState = HS_NEED_PERMISSION;
      hotspotError = "Izin lokasi ditolak. Hotspot lokal membutuhkan izin Lokasi (Fine Location) di Android 10.";
      renderHotspot();
    }
  }

  @Override protected void onNewIntent(Intent i) {
    super.onNewIntent(i);
    setIntent(i);
    handleIntent(i);
  }

  @Override protected void onResume() {
    super.onResume();
    if (autoStartAllowed && reservation == null && hotspotState != HS_STARTING
        && (hotspotState == HS_NEED_PERMISSION || hotspotState == HS_LOCATION_OFF)
        && hasLocationPermission()) {
      hotspotError = null;
      startHotspotFlow();
    }
    refreshLive();
  }

  @Override protected void onPause() {
    super.onPause();
    handler.removeCallbacks(tick); // tidak ada pekerjaan latar saat layar tidak terlihat
    saveFields();
  }

  @Override protected void onDestroy() {
    super.onDestroy();
    stopReservation();
  }

  private void handleIntent(Intent i) {
    if (i != null && i.getBooleanExtra(EXTRA_OPEN_TETHER, false)) {
      i.removeExtra(EXTRA_OPEN_TETHER);
      openHotspotSettings();
    }
  }

  // ---------- UI ----------

  private int dp(int v) { return Math.round(v * density); }

  private GradientDrawable shape(int color, int radiusPx) {
    GradientDrawable d = new GradientDrawable();
    d.setColor(color);
    d.setCornerRadius(radiusPx);
    return d;
  }

  private TextView text(String s, int sizeSp, int color) {
    TextView t = new TextView(this);
    t.setText(s);
    t.setTextSize(sizeSp);
    t.setTextColor(color);
    return t;
  }

  private void add(LinearLayout parent, View v, int topDp) {
    LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(-1, -2);
    p.topMargin = dp(topDp);
    parent.addView(v, p);
  }

  private LinearLayout card(LinearLayout root) {
    LinearLayout l = new LinearLayout(this);
    l.setOrientation(LinearLayout.VERTICAL);
    l.setPadding(dp(16), dp(14), dp(16), dp(16));
    l.setBackground(shape(PANEL, dp(16)));
    add(root, l, 12);
    return l;
  }

  private EditText field(String hint, int inputType, String saved) {
    EditText e = new EditText(this);
    e.setSingleLine(true);
    e.setInputType(inputType);
    e.setTextColor(WHITE);
    e.setHintTextColor(MUTED);
    e.setHint(hint);
    e.setTextSize(15);
    e.setPadding(dp(12), dp(10), dp(12), dp(10));
    e.setBackground(shape(FIELD, dp(12)));
    e.setText(sp.getString(saved, ""));
    return e;
  }

  private Button button(String label, boolean primary) {
    Button b = new Button(this);
    b.setText(label);
    b.setAllCaps(false);
    b.setStateListAnimator(null);
    b.setMinHeight(dp(48));
    b.setMinimumHeight(dp(48));
    b.setTextColor(primary ? ON_BLUE : BLUE);
    GradientDrawable base = shape(primary ? BLUE : Color.TRANSPARENT, dp(14));
    if (!primary) base.setStroke(dp(1), BLUE);
    b.setBackground(new RippleDrawable(ColorStateList.valueOf(0x33FFFFFF), base, shape(WHITE, dp(14))));
    return b;
  }

  private void build() {
    ScrollView scroll = new ScrollView(this);
    scroll.setBackgroundColor(BG);
    scroll.setFillViewport(true);
    LinearLayout root = new LinearLayout(this);
    root.setOrientation(LinearLayout.VERTICAL);
    root.setPadding(dp(16), dp(20), dp(16), dp(24));
    scroll.addView(root);
    setContentView(scroll);

    TextView brand = text("HOTSPOT MASTER", 22, WHITE);
    brand.setTypeface(null, android.graphics.Typeface.BOLD);
    add(root, brand, 0);
    add(root, text("Hotspot langsung aktif + QR untuk dibagikan • Android 10", 13, MUTED), 2);

    // Hotspot lokal otomatis + QR
    LinearLayout c = card(root);
    add(c, text("HOTSPOT & QR", 16, WHITE), 0);
    hotspotStatus = text("", 14, BLUE);
    add(c, hotspotStatus, 8);

    hotspotQr = new ImageView(this);
    hotspotQr.setScaleType(ImageView.ScaleType.FIT_CENTER);
    hotspotQr.setBackground(shape(WHITE, dp(14)));
    hotspotQr.setPadding(dp(10), dp(10), dp(10), dp(10));
    hotspotQr.setContentDescription("QR code hotspot untuk dibagikan");
    LinearLayout.LayoutParams qrLp = new LinearLayout.LayoutParams(dp(232), dp(232));
    qrLp.gravity = Gravity.CENTER_HORIZONTAL;
    qrLp.topMargin = dp(12);
    c.addView(hotspotQr, qrLp);

    hotspotSsidText = text("", 13, WHITE);
    add(c, hotspotSsidText, 10);

    hotspotPassRow = new LinearLayout(this);
    hotspotPassRow.setOrientation(LinearLayout.HORIZONTAL);
    hotspotPassRow.setGravity(Gravity.CENTER_VERTICAL);
    hotspotPassText = text("", 13, WHITE);
    hotspotPassRow.addView(hotspotPassText, new LinearLayout.LayoutParams(0, -2, 1));
    hotspotPassToggle = text("Tampilkan", 13, BLUE);
    hotspotPassToggle.setPadding(dp(10), dp(6), 0, dp(6));
    hotspotPassToggle.setOnClickListener(v -> {
      showHotspotPass = !showHotspotPass;
      renderHotspot();
    });
    hotspotPassRow.addView(hotspotPassToggle, new LinearLayout.LayoutParams(-2, -2));
    add(c, hotspotPassRow, 6);

    hotspotHint = text("", 11, MUTED);
    add(c, hotspotHint, 8);
    hotspotErrorText = text("", 12, WARN);
    add(c, hotspotErrorText, 6);

    hotspotAction = button("NYALAKAN HOTSPOT", true);
    hotspotAction.setOnClickListener(v -> onHotspotAction());
    add(c, hotspotAction, 10);

    Button open = button("BUKA PENGATURAN HOTSPOT SISTEM", false);
    open.setOnClickListener(v -> openHotspotSettings());
    add(c, open, 8);

    status = text("", 12, MUTED);
    add(c, status, 8);

    // Profil Wi-Fi sistem & QR manual
    LinearLayout cfg = card(root);
    add(cfg, text("PROFIL WI-FI SISTEM & QR MANUAL", 16, WHITE), 0);
    ssid = field("Nama hotspot (SSID)", InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS, "ssid");
    add(cfg, ssid, 10);
    pass = field("Password Wi-Fi (8–63 karakter)",
        InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS, "pass");
    add(cfg, pass, 8);
    add(cfg, text("Untuk hotspot sistem (tethering internet) yang diatur dari Pengaturan. Tidak mengubah SSID/password sistem.", 11, MUTED), 8);
    Button qr = button("BUAT QR CODE WI-FI", true);
    qr.setOnClickListener(v -> showQr());
    add(cfg, qr, 10);

    // Statistik
    LinearLayout st = card(root);
    add(st, text("STATISTIK PERANGKAT", 16, WHITE), 0);
    stats = text("", 13, MUTED);
    add(st, stats, 10);
    Button refresh = button("PERBARUI STATISTIK", false);
    refresh.setOnClickListener(v -> refreshLive());
    add(st, refresh, 10);

    // Batas waktu & kuota
    LinearLayout lim = card(root);
    add(lim, text("BATAS WAKTU & KUOTA", 16, WHITE), 0);
    int dec = InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_FLAG_DECIMAL;
    hours = field("Batas waktu dalam jam (mis. 1.5), kosongkan jika tidak dipakai", dec, "hours");
    add(lim, hours, 10);
    quota = field("Batas kuota GB (mis. 2.5), kosongkan jika tidak dipakai", dec, "quota");
    add(lim, quota, 8);
    limitText = text("", 13, MUTED);
    add(lim, limitText, 10);
    Button start = button("MULAI PEMANTAUAN BATAS", true);
    start.setOnClickListener(v -> startLimit());
    add(lim, start, 10);
    Button stop = button("HENTIKAN PEMANTAUAN", false);
    stop.setOnClickListener(v -> stopLimit());
    add(lim, stop, 8);
    Button bg = button("IZINKAN BERJALAN DI LATAR BELAKANG", false);
    bg.setOnClickListener(v -> openBackgroundSettings());
    add(lim, bg, 8);
    add(lim, text("PENTING: Android 10 tidak mengizinkan aplikasi mematikan hotspot sendiri. Saat batas tercapai Anda "
        + "mendapat notifikasi dengan tombol pintasan ke pengaturan hotspot. Kuota dihitung dari total data seluler "
        + "perangkat sejak pemantauan dimulai (termasuk pemakaian HP sendiri), bukan meter khusus tethering. "
        + "Pada Realme/ColorOS, aktifkan izin latar belakang agar alarm tidak dihentikan sistem.", 11, MUTED), 10);

    renderHotspot();
  }

  // ---------- pembaruan tampilan (hanya saat terlihat) ----------

  private void refreshLive() {
    handler.removeCallbacks(tick);
    boolean on = Core.hotspotLikelyOn();
    status.setText(on ? "Sistem: ● antarmuka hotspot terdeteksi aktif" : "Sistem: ○ antarmuka hotspot tidak terdeteksi");
    status.setTextColor(on ? GREEN : MUTED);

    long rx = TrafficStats.getMobileRxBytes(), tx = TrafficStats.getMobileTxBytes();
    boolean ok = rx >= 0 && tx >= 0;
    stats.setText("Data seluler diterima: " + Core.fmt(rx) + "\nData seluler terkirim: " + Core.fmt(tx)
        + "\nTotal: " + (ok ? Core.fmt(rx + tx) : "Tidak tersedia")
        + "\nAngka sejak perangkat menyala dan mencakup semua trafik seluler, bukan khusus pengguna hotspot.");

    long end = sp.getLong("endAt", 0), q = sp.getLong("quotaBytes", 0);
    StringBuilder s = new StringBuilder();
    if (end > 0) {
      long left = end - System.currentTimeMillis();
      if (left > 0) { long min = (left + 59_999L) / 60_000L; s.append("Sisa waktu: ").append(min / 60).append("j ").append(min % 60).append("m"); }
      else s.append("Batas waktu tercapai — matikan hotspot dari pengaturan");
    }
    if (q > 0) {
      long used = Core.updateUsed(this);
      if (s.length() > 0) s.append('\n');
      s.append("Kuota: ").append(Core.fmt(used)).append(" dari ").append(Core.fmt(q))
          .append(" (").append(Math.min(100, used * 100 / q)).append("%)");
      if (sp.getBoolean("quotaDone", false)) s.append(" — batas tercapai");
    }
    limitText.setText(s.length() == 0 ? "Belum ada batas aktif" : s.toString());
    handler.postDelayed(tick, REFRESH_MS);
  }

  // ---------- hotspot lokal otomatis + QR ----------

  private boolean hasLocationPermission() {
    return checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED;
  }

  private boolean isLocationEnabled() {
    LocationManager lm = getSystemService(LocationManager.class);
    return lm != null && lm.isLocationEnabled();
  }

  private void autoStartOnLaunch() {
    autoStartAllowed = true;
    if (!hasLocationPermission()) {
      requestHotspotPermission(true);
      return;
    }
    startHotspotFlow();
  }

  private void requestHotspotPermission(boolean fromLaunch) {
    if (hasLocationPermission()) {
      startHotspotFlow();
      return;
    }
    if (!fromLaunch && sp.getBoolean("locAsked", false)
        && !shouldShowRequestPermissionRationale(Manifest.permission.ACCESS_FINE_LOCATION)) {
      openAppSettings();
      return;
    }
    sp.edit().putBoolean("locAsked", true).apply();
    hotspotState = HS_NEED_PERMISSION;
    hotspotError = "Izinkan akses Lokasi agar aplikasi bisa menyalakan hotspot lokal dan membuat QR.";
    renderHotspot();
    requestPermissions(new String[] { Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION }, REQ_LOCATION);
  }

  private void startHotspotFlow() {
    if (hotspotState == HS_STARTING || reservation != null) return;
    if (!hasLocationPermission()) {
      hotspotState = HS_NEED_PERMISSION;
      hotspotError = "Izin lokasi diperlukan untuk menyalakan hotspot lokal.";
      renderHotspot();
      return;
    }
    if (!isLocationEnabled()) {
      hotspotState = HS_LOCATION_OFF;
      hotspotError = "Lokasi (GPS) sedang mati. Aktifkan Lokasi agar hotspot lokal bisa dinyalakan.";
      renderHotspot();
      return;
    }
    startLocalOnlyHotspot();
  }

  private void startLocalOnlyHotspot() {
    WifiManager wifi = (WifiManager) getApplicationContext().getSystemService(Context.WIFI_SERVICE);
    if (wifi == null) {
      hotspotState = HS_ERROR;
      hotspotError = "Wi-Fi tidak tersedia di perangkat ini.";
      renderHotspot();
      return;
    }
    stopReservation();
    final int attempt = ++hotspotAttempt;
    hotspotState = HS_STARTING;
    hotspotError = null;
    hotspotSsid = null;
    hotspotPass = null;
    lastHotspotQrData = null;
    renderHotspot();
    handler.postDelayed(hotspotTimeout, HOTSPOT_TIMEOUT_MS);
    try {
      wifi.startLocalOnlyHotspot(new WifiManager.LocalOnlyHotspotCallback() {
        @Override public void onStarted(WifiManager.LocalOnlyHotspotReservation res) {
          if (attempt != hotspotAttempt) {
            try { res.close(); } catch (Exception ignored) { }
            return;
          }
          handler.removeCallbacks(hotspotTimeout);
          reservation = res;
          readHotspotInfo(res);
          showHotspotPass = false;
          hotspotState = HS_ACTIVE;
          hotspotError = null;
          renderHotspot();
        }

        @Override public void onStopped() {
          if (attempt != hotspotAttempt) return;
          handler.removeCallbacks(hotspotTimeout);
          reservation = null;
          hotspotSsid = null;
          hotspotPass = null;
          lastHotspotQrData = null;
          hotspotState = HS_IDLE;
          hotspotError = "Hotspot dimatikan sistem.";
          autoStartAllowed = false;
          renderHotspot();
        }

        @Override public void onFailed(int reason) {
          if (attempt != hotspotAttempt) return;
          handler.removeCallbacks(hotspotTimeout);
          hotspotState = HS_ERROR;
          hotspotError = hotspotFailMessage(reason);
          renderHotspot();
        }
      }, handler);
    } catch (Exception e) {
      handler.removeCallbacks(hotspotTimeout);
      hotspotState = HS_ERROR;
      hotspotError = "Hotspot gagal dinyalakan (" + e.getClass().getSimpleName() + "). Periksa izin Lokasi dan Wi-Fi.";
      renderHotspot();
    }
  }

  private void onHotspotTimeout() {
    if (hotspotState != HS_STARTING) return;
    hotspotAttempt++;
    hotspotState = HS_ERROR;
    hotspotError = "Waktu habis saat menyalakan hotspot. Coba lagi.";
    renderHotspot();
  }

  private String hotspotFailMessage(int reason) {
    if (reason == WifiManager.LocalOnlyHotspotCallback.ERROR_NO_CHANNEL) {
      return "Tidak ada kanal Wi-Fi yang tersedia untuk hotspot.";
    }
    if (reason == WifiManager.LocalOnlyHotspotCallback.ERROR_INCOMPATIBLE_MODE) {
      return "Mode Wi-Fi tidak kompatibel. Putuskan koneksi Wi-Fi lalu coba lagi.";
    }
    if (reason == WifiManager.LocalOnlyHotspotCallback.ERROR_TETHERING_DISALLOWED) {
      return "Tethering tidak diizinkan di perangkat ini (mungkin dibatasi operator atau kebijakan perangkat).";
    }
    return "Hotspot gagal dinyalakan. Coba lagi atau gunakan pengaturan hotspot sistem.";
  }

  private void stopReservation() {
    hotspotAttempt++;
    handler.removeCallbacks(hotspotTimeout);
    WifiManager.LocalOnlyHotspotReservation r = reservation;
    reservation = null;
    if (r != null) {
      try { r.close(); } catch (Exception ignored) { }
    }
  }

  private void stopHotspot() {
    stopReservation();
    hotspotSsid = null;
    hotspotPass = null;
    lastHotspotQrData = null;
    hotspotState = HS_IDLE;
    hotspotError = "Hotspot dimatikan.";
    autoStartAllowed = false;
    renderHotspot();
  }

  private void onHotspotAction() {
    switch (hotspotState) {
      case HS_ACTIVE:
        stopHotspot();
        break;
      case HS_NEED_PERMISSION:
        if (hasLocationPermission()) startHotspotFlow();
        else requestHotspotPermission(false);
        break;
      case HS_LOCATION_OFF:
        openLocationSettings();
        break;
      case HS_STARTING:
        break;
      default:
        autoStartAllowed = true;
        hotspotError = null;
        hotspotState = HS_IDLE;
        startHotspotFlow();
        break;
    }
  }

  private void openLocationSettings() {
    try {
      startActivity(new Intent(Settings.ACTION_LOCATION_SOURCE_SETTINGS));
    } catch (Exception e) {
      toast("Aktifkan Lokasi (GPS) dari pengaturan cepat");
    }
  }

  private void openAppSettings() {
    try {
      startActivity(new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:" + getPackageName())));
    } catch (ActivityNotFoundException e) {
      toast("Buka Setelan > Aplikasi > HOTSPOT MASTER > Izin");
    }
  }

  @SuppressWarnings("deprecation")
  private void readHotspotInfo(WifiManager.LocalOnlyHotspotReservation res) {
    String s = null, p = null;
    try {
      if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
        SoftApConfiguration cfg = res.getSoftApConfiguration();
        if (cfg != null) {
          s = cleanWifiValue(cfg.getSsid());
          p = cleanWifiValue(cfg.getPassphrase());
        }
      } else {
        WifiConfiguration cfg = res.getWifiConfiguration();
        if (cfg != null) {
          s = cleanWifiValue(cfg.SSID);
          p = cleanWifiValue(cfg.preSharedKey);
        }
      }
    } catch (Exception ignored) {
    }
    hotspotSsid = s;
    hotspotPass = p;
  }

  private static String cleanWifiValue(String raw) {
    if (raw == null) return null;
    String v = raw.trim();
    if (v.length() >= 2 && v.startsWith("\"") && v.endsWith("\"")) v = v.substring(1, v.length() - 1).trim();
    if (v.isEmpty() || v.toLowerCase(java.util.Locale.US).startsWith("<unknown")) return null;
    return v;
  }

  private void renderHotspot() {
    if (hotspotStatus == null) return;
    switch (hotspotState) {
      case HS_STARTING:
        hotspotStatus.setText("…  Menyalakan hotspot lokal...");
        hotspotStatus.setTextColor(BLUE);
        break;
      case HS_ACTIVE:
        hotspotStatus.setText("●  HOTSPOT AKTIF — pindai QR untuk terhubung");
        hotspotStatus.setTextColor(GREEN);
        break;
      case HS_NEED_PERMISSION:
        hotspotStatus.setText("●  IZIN LOKASI DIBUTUHKAN");
        hotspotStatus.setTextColor(WARN);
        break;
      case HS_LOCATION_OFF:
        hotspotStatus.setText("●  LOKASI (GPS) MATI");
        hotspotStatus.setTextColor(WARN);
        break;
      case HS_ERROR:
        hotspotStatus.setText("●  HOTSPOT GAGAL DINYALAKAN");
        hotspotStatus.setTextColor(WARN);
        break;
      default:
        hotspotStatus.setText("○  Hotspot lokal belum aktif");
        hotspotStatus.setTextColor(BLUE);
        break;
    }

    boolean active = hotspotState == HS_ACTIVE;
    boolean hasQr = active && hotspotSsid != null;
    if (hasQr) {
      String data = Core.wifiQrPayload(hotspotSsid, hotspotPass);
      if (!data.equals(lastHotspotQrData)) {
        try {
          int target = Math.min(getResources().getDisplayMetrics().widthPixels - dp(96), dp(212));
          hotspotQr.setImageBitmap(qr(data, target));
          lastHotspotQrData = data;
        } catch (Exception e) {
          lastHotspotQrData = null;
          hotspotQr.setImageDrawable(null);
        }
      }
      hotspotQr.setVisibility(View.VISIBLE);
    } else {
      hotspotQr.setVisibility(View.GONE);
    }

    if (active && hotspotSsid != null) {
      hotspotSsidText.setText("Nama hotspot (SSID): " + hotspotSsid);
      hotspotSsidText.setVisibility(View.VISIBLE);
    } else {
      hotspotSsidText.setVisibility(View.GONE);
    }

    if (active && hotspotPass != null) {
      hotspotPassText.setText("Password: " + (showHotspotPass ? hotspotPass : "••••••••"));
      hotspotPassToggle.setText(showHotspotPass ? "Sembunyikan" : "Tampilkan");
      hotspotPassRow.setVisibility(View.VISIBLE);
    } else {
      hotspotPassRow.setVisibility(View.GONE);
    }

    if (active && hotspotSsid == null) {
      hotspotHint.setText("Hotspot aktif, tetapi nama/password tidak bisa dibaca dari sistem. Lihat di Pengaturan hotspot sistem.");
    } else {
      hotspotHint.setText("Hotspot lokal dibuat otomatis oleh aplikasi (tanpa internet). Untuk tethering internet, gunakan pengaturan hotspot sistem di bawah.");
    }

    if (hotspotError != null && !hotspotError.isEmpty()) {
      hotspotErrorText.setText(hotspotError);
      hotspotErrorText.setVisibility(View.VISIBLE);
    } else {
      hotspotErrorText.setVisibility(View.GONE);
    }

    switch (hotspotState) {
      case HS_ACTIVE:
        hotspotAction.setText("MATIKAN HOTSPOT");
        hotspotAction.setEnabled(true);
        break;
      case HS_STARTING:
        hotspotAction.setText("MENYALAKAN HOTSPOT...");
        hotspotAction.setEnabled(false);
        break;
      case HS_NEED_PERMISSION:
        hotspotAction.setText("BERI IZIN LOKASI");
        hotspotAction.setEnabled(true);
        break;
      case HS_LOCATION_OFF:
        hotspotAction.setText("BUKA PENGATURAN LOKASI");
        hotspotAction.setEnabled(true);
        break;
      default:
        hotspotAction.setText("NYALAKAN HOTSPOT");
        hotspotAction.setEnabled(true);
        break;
    }

    if (hasQr) {
      hotspotQr.setOnClickListener(v -> showQrDialog(hotspotSsid, hotspotPass, "QR Hotspot"));
    } else {
      hotspotQr.setOnClickListener(null);
    }
  }

  // ---------- aksi ----------

  private void openHotspotSettings() {
    try {
      startActivity(new Intent("android.settings.TETHER_SETTINGS"));
    } catch (Exception e) {
      startActivity(new Intent(Settings.ACTION_SETTINGS));
    }
  }

  private void openBackgroundSettings() {
    try {
      startActivity(new Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS));
    } catch (ActivityNotFoundException e) {
      startActivity(new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:" + getPackageName())));
    }
  }

  private double num(EditText e) {
    String t = e.getText().toString().trim().replace(',', '.');
    if (t.isEmpty()) return 0;
    try {
      double v = Double.parseDouble(t);
      return (Double.isNaN(v) || Double.isInfinite(v) || v < 0) ? -1 : v;
    } catch (NumberFormatException x) {
      return -1;
    }
  }

  private void startLimit() {
    double h = num(hours), q = num(quota);
    if (h < 0 || h > 168) { toast("Jam tidak valid (maksimal 168)"); return; }
    if (q < 0 || q > 10000) { toast("Kuota tidak valid (maksimal 10000 GB)"); return; }
    if (h == 0 && q == 0) { toast("Isi batas waktu dan/atau kuota"); return; }
    if (q > 0 && Core.mobileTotal() < 0) { toast("Penghitung data seluler tidak tersedia di perangkat ini"); return; }

    Core.clearLimits(this); // mulai dari keadaan bersih
    SharedPreferences.Editor ed = sp.edit();
    if (h > 0) {
      long end = System.currentTimeMillis() + (long) (h * 3600000.0);
      ed.putLong("endAt", end);
      Core.scheduleTime(this, end);
    }
    if (q > 0) {
      ed.putLong("quotaBytes", (long) (q * 1073741824.0)).putLong("usedBytes", 0)
          .putLong("lastTotal", Core.mobileTotal())
          .putInt("lastBoot", Settings.Global.getInt(getContentResolver(), Settings.Global.BOOT_COUNT, -1));
      Core.scheduleCheck(this, Core.CHECK_SLOW);
    }
    ed.apply();
    saveFields();
    toast("Pemantauan dimulai");
    refreshLive();
  }

  private void stopLimit() {
    Core.clearLimits(this);
    toast("Pemantauan dihentikan");
    refreshLive();
  }

  private void saveFields() {
    sp.edit().putString("ssid", ssid.getText().toString()).putString("pass", pass.getText().toString())
        .putString("hours", hours.getText().toString()).putString("quota", quota.getText().toString()).apply();
  }

  // ---------- QR Wi-Fi ----------

  private Bitmap qr(String data, int targetPx) throws Exception {
    Map<EncodeHintType, Object> hints = new EnumMap<>(EncodeHintType.class);
    hints.put(EncodeHintType.CHARACTER_SET, "UTF-8");
    hints.put(EncodeHintType.ERROR_CORRECTION, ErrorCorrectionLevel.M);
    BitMatrix m = new QRCodeWriter().encode(data, BarcodeFormat.QR_CODE, 0, 0, hints); // ukuran minimum, diskalakan bulat di bawah
    int w = m.getWidth();
    int scale = Math.max(1, targetPx / w), size = w * scale;
    int[] px = new int[size * size];
    for (int y = 0; y < size; y++) {
      int my = y / scale, row = y * size;
      for (int x = 0; x < size; x++) px[row + x] = m.get(x / scale, my) ? Color.BLACK : Color.WHITE;
    }
    Bitmap bmp = Bitmap.createBitmap(size, size, Bitmap.Config.RGB_565);
    bmp.setPixels(px, 0, size, 0, 0, size, size); // satu panggilan, bukan 400 ribu setPixel
    return bmp;
  }

  private void showQr() {
    String s = ssid.getText().toString().trim(), p = pass.getText().toString();
    if (s.isEmpty()) { toast("Isi nama hotspot (SSID) terlebih dahulu"); return; }
    if (!p.isEmpty() && (p.length() < 8 || p.length() > 63)) {
      toast("Password WPA harus 8–63 karakter (kosongkan untuk jaringan terbuka)");
      return;
    }
    showQrDialog(s, p, "QR Wi-Fi");
  }

  private void showQrDialog(String s, String p, String title) {
    try {
      String data = Core.wifiQrPayload(s, p);
      int target = Math.min(getResources().getDisplayMetrics().widthPixels - dp(100), dp(320));
      Bitmap bmp = qr(data, target);
      ImageView iv = new ImageView(this);
      iv.setImageBitmap(bmp);
      LinearLayout box = new LinearLayout(this);
      box.setOrientation(LinearLayout.VERTICAL);
      box.setPadding(dp(20), dp(16), dp(20), dp(8));
      LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(bmp.getWidth(), bmp.getHeight());
      lp.gravity = Gravity.CENTER_HORIZONTAL;
      box.addView(iv, lp);
      TextView cap = text("Scan untuk terhubung ke " + s, 14, WHITE);
      cap.setGravity(Gravity.CENTER);
      add(box, cap, 12);
      new AlertDialog.Builder(this).setTitle(title).setView(box).setPositiveButton("Tutup", null).show();
    } catch (Exception e) {
      toast("QR gagal dibuat");
    }
  }

  private void toast(String s) { Toast.makeText(this, s, Toast.LENGTH_LONG).show(); }
}
