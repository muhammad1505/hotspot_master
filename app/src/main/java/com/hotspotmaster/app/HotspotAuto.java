package com.hotspotmaster.app;

import android.accessibilityservice.AccessibilityService;
import android.accessibilityservice.GestureDescription;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.graphics.Path;
import android.graphics.Rect;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.provider.Settings;
import android.view.accessibility.AccessibilityEvent;
import android.view.accessibility.AccessibilityNodeInfo;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Locale;
import java.util.regex.Pattern;

/**
 * Otomasi hotspot sistem lewat layanan aksesibilitas.
 * Alurnya: buka pengaturan hotspot, nyalakan/matikan sakelar Wi-Fi hotspot,
 * baca nama & sandi (termasuk membuka dialog sandi bila tersamar), lalu kembali ke aplikasi.
 * Hotspot yang dinyalakan adalah tethering sistem sehingga tetap membagikan internet.
 */
final class HotspotAuto {
  private HotspotAuto() {}

  interface Listener {
    void onHotspotAutoChanged();
  }

  static final int OP_NONE = 0, OP_START = 1, OP_STOP = 2, OP_SYNC = 3;

  private static final long CHECK_DELAY_MS = 280L;
  private static final long RETRY_DELAY_MS = 600L;
  private static final long STEP_TIMEOUT_MS = 25_000L;
  private static final long TOGGLE_STABLE_MS = 10_000L;
  private static final long CLICK_GAP_MS = 2_600L;
  private static final int DIALOG_NONE = 0, DIALOG_OPENING = 1, DIALOG_CLOSING = 2;
  private static final int FIELD_NONE = 0, FIELD_SSID = 1, FIELD_PASS = 2;
  private static final int MAX_NODES = 1400;

  private static final Pattern WHITESPACE = Pattern.compile("\\s+");
  private static final String[] IGNORE_TEXTS = {
      "tampilkan", "sembunyikan", "tampilkan sandi", "tampilkan kata sandi",
      "sembunyikan sandi", "sembunyikan kata sandi", "show", "hide", "show password",
      "hide password", "bagikan", "bagikan hotspot", "bagikan hotspot wi-fi",
      "bagikan hotspot wifi", "share", "share hotspot", "ubah", "change",
      "on", "off", "aktif", "nonaktif", "ok", "batal", "cancel", "simpan", "save",
      "ya", "yes", "izinkan", "allow", "lanjutkan", "continue", "turn on", "turn off",
      "matikan", "nyalakan", "aktifkan", "nonaktifkan", "enable", "disable"
  };
  private static final String[] CONFIRM_TEXTS = {
      "ok", "oke", "ya", "yes", "aktifkan", "nyalakan", "turn on", "enable",
      "matikan", "turn off", "lanjutkan", "continue", "izinkan", "allow"
  };
  private static final String[] EXCLUDE_SWITCH_PARTS = {
      "usb", "bluetooth", "nfc", "ethernet", "otomatis", "automatically", "auto-off",
      "auto off", "auto turn off", "airplane", "pesawat", "mobile data", "data seluler",
      "wifi calling", "wi-fi calling", "wlan calling", "hotspot 2.0", "bagikan hotspot",
      "share hotspot", "berbagi hotspot"
  };
  private static final String[] HOTSPOT_NAV_TEXTS = {
      "hotspot & tethering", "tethering & hotspot", "tethering & portable hotspot",
      "hotspot wi-fi", "wi-fi hotspot", "wifi hotspot", "hotspot pribadi",
      "personal hotspot", "hotspot portabel", "portable hotspot", "hotspot seluler",
      "mobile hotspot", "portable wi-fi hotspot", "hotspot portable", "hotspot wi fi"
  };
  private static final String[] BROAD_NAV_TEXTS = {
      "other wireless connections", "koneksi nirkabel lainnya", "other wireless connection",
      "network & internet", "jaringan & internet", "koneksi & internet"
  };

  private static final Handler handler = new Handler(Looper.getMainLooper());
  private static final ArrayList<Listener> listeners = new ArrayList<>();
  @Volatile private static AccessibilityService service;
  private static Context appContext;

  @Volatile private static boolean running;
  @Volatile private static int operation = OP_NONE;
  @Volatile private static boolean hotspotOn;
  @Volatile private static String ssid;
  @Volatile private static String password;
  @Volatile private static String error;

  private static boolean checkPending;
  private static boolean toggleClicked;
  private static long toggleStartedAt;
  private static long lastClickAt;
  private static int toggleClicks;
  private static boolean confirmClicked;
  private static int navClicks;
  private static long lastNavAt;
  private static long pageWaitStartedAt;
  private static int dialogField = FIELD_NONE;
  private static int dialogPhase = DIALOG_NONE;
  private static long dialogStartedAt;
  private static boolean passwordDialogTried;
  private static boolean ssidDialogTried;
  private static int readRetries;
  private static int scrollAttempts;
  private static Runnable timeoutRunnable;

  private static final class Entry {
    final AccessibilityNodeInfo node;
    final String raw;
    final String norm;

    Entry(AccessibilityNodeInfo node, String raw) {
      this.node = node;
      this.raw = raw;
      this.norm = normalize(raw);
    }
  }

  private static final class FieldResult {
    String value;
    boolean masked;
    AccessibilityNodeInfo labelNode;
  }

  // ---------- API untuk MainActivity ----------

  static boolean isRunning() { return running; }
  static int getOperation() { return operation; }
  static boolean isHotspotOn() { return hotspotOn; }
  static String getSsid() { return ssid; }
  static String getPassword() { return password; }
  static String getError() { return error; }
  static boolean isConnected() { return service != null; }

  static void addListener(Listener l) {
    if (l != null && !listeners.contains(l)) listeners.add(l);
  }

  static void removeListener(Listener l) {
    listeners.remove(l);
  }

  private static void notifyListeners() {
    handler.post(() -> {
      ArrayList<Listener> copy = new ArrayList<>(listeners);
      for (Listener l : copy) l.onHotspotAutoChanged();
    });
  }

  static boolean isServiceEnabled(Context context) {
    ComponentName expected = new ComponentName(context.getApplicationContext(), HotspotAutoService.class);
    String enabled;
    try {
      enabled = Settings.Secure.getString(context.getContentResolver(),
          Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES);
    } catch (Exception e) {
      return false;
    }
    if (enabled == null) return false;
    for (String entry : enabled.split(":")) {
      ComponentName cn = ComponentName.unflattenFromString(entry.trim());
      if (expected.equals(cn)) return true;
    }
    return false;
  }

  /** Membuka layar hotspot/penambatan; dicoba beberapa pintasan bawaan Android lalu Setelan. */
  static boolean openHotspotSettings(Context context) {
    String[] actions = { "android.settings.TETHER_SETTINGS", "com.android.settings.WIFI_TETHER_SETTINGS" };
    for (String action : actions) {
      try {
        Intent i = new Intent(action).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        context.startActivity(i);
        return true;
      } catch (Exception ignored) {
      }
    }
    try {
      Intent i = new Intent(Settings.ACTION_WIRELESS_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
      context.startActivity(i);
      return true;
    } catch (Exception ignored) {
    }
    try {
      Intent i = new Intent(Settings.ACTION_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
      context.startActivity(i);
      return true;
    } catch (Exception e) {
      return false;
    }
  }

  static boolean start(Context context, int op) {
    if (running) return false;
    Context app = context.getApplicationContext();
    if (!isServiceEnabled(app)) {
      error = "Layanan aksesibilitas belum diaktifkan.";
      notifyListeners();
      return false;
    }
    if (service == null) {
      error = "Layanan aksesibilitas belum tersambung.";
      notifyListeners();
      return false;
    }
    appContext = app;
    operation = op;
    running = true;
    error = null;
    checkPending = false;
    toggleClicked = false;
    toggleStartedAt = 0;
    lastClickAt = 0;
    toggleClicks = 0;
    confirmClicked = false;
    navClicks = 0;
    lastNavAt = 0;
    pageWaitStartedAt = SystemClock.uptimeMillis();
    dialogField = FIELD_NONE;
    dialogPhase = DIALOG_NONE;
    dialogStartedAt = 0;
    passwordDialogTried = false;
    ssidDialogTried = false;
    readRetries = 0;
    scrollAttempts = 0;
    if (timeoutRunnable != null) handler.removeCallbacks(timeoutRunnable);
    if (op == OP_STOP) {
      ssid = null;
      password = null;
    } else if (op == OP_START) {
      hotspotOn = false;
    }
    notifyListeners();
    if (!openHotspotSettings(app)) {
      running = false;
      error = "Pengaturan hotspot tidak dapat dibuka.";
      notifyListeners();
      return false;
    }
    timeoutRunnable = () -> {
      if (running) finishError("Waktu habis saat mengotomatiskan hotspot. Coba lagi atau buka pengaturan hotspot manual.");
    };
    handler.postDelayed(timeoutRunnable, STEP_TIMEOUT_MS);
    scheduleCheck(700);
    return true;
  }

  // ---------- koneksi layanan & event ----------

  static void onServiceConnected(AccessibilityService svc) {
    service = svc;
    notifyListeners();
  }

  static void onServiceDisconnected(AccessibilityService svc) {
    if (service == svc) service = null;
    if (running) {
      running = false;
      error = "Layanan aksesibilitas terputus.";
      cleanupCallbacks();
    }
    notifyListeners();
  }

  static void onAccessibilityEvent(AccessibilityEvent event) {
    if (!running || event == null) return;
    CharSequence p = event.getPackageName();
    if (p == null) return;
    String pkg = p.toString();
    if (!isInspectablePackage(pkg)) return;
    scheduleCheck(CHECK_DELAY_MS);
  }

  private static boolean isSettingsPackage(String pkg) {
    if (pkg == null) return false;
    return pkg.equals("com.android.settings") || pkg.endsWith(".settings")
        || pkg.contains(".settings.") || pkg.contains("settings");
  }

  private static boolean isInspectablePackage(String pkg) {
    if (isSettingsPackage(pkg)) return true;
    if (pkg == null) return false;
    return pkg.equals("android") || pkg.equals("com.android.phone")
        || pkg.toLowerCase(Locale.US).contains("provision");
  }

  private static void cleanupCallbacks() {
    handler.removeCallbacksAndMessages(null);
    checkPending = false;
    timeoutRunnable = null;
  }

  private static void scheduleCheck(long delay) {
    if (!running || checkPending) return;
    checkPending = true;
    handler.postDelayed(() -> {
      checkPending = false;
      if (!running) return;
      try {
        inspectScreen();
      } catch (Exception e) {
        finishError("Otomasi hotspot gagal (" + e.getClass().getSimpleName() + "). Coba lagi.");
      }
    }, delay);
  }

  private static void finishSuccess() {
    if (!running) return;
    running = false;
    error = null;
    cleanupCallbacks();
    if (operation == OP_STOP) {
      hotspotOn = false;
      ssid = null;
      password = null;
    }
    notifyListeners();
    returnToApp();
  }

  private static void finishError(String message) {
    if (!running) return;
    running = false;
    error = message;
    cleanupCallbacks();
    notifyListeners();
    returnToApp();
  }

  private static void returnToApp() {
    final Context ctx = appContext;
    if (ctx == null) return;
    returnStep(ctx, 0);
  }

  private static void returnStep(final Context ctx, final int attempt) {
    final AccessibilityService svc = service;
    String pkg = "";
    if (svc != null) {
      try {
        AccessibilityNodeInfo root = svc.getRootInActiveWindow();
        if (root != null && root.getPackageName() != null) pkg = root.getPackageName().toString();
      } catch (Exception ignored) {
      }
    }
    if (svc != null && isInspectablePackage(pkg) && !pkg.equals(ctx.getPackageName()) && attempt < 5) {
      try {
        svc.performGlobalAction(AccessibilityService.GLOBAL_ACTION_BACK);
      } catch (Exception ignored) {
      }
      handler.postDelayed(() -> returnStep(ctx, attempt + 1), 260);
      return;
    }
    if (pkg.equals(ctx.getPackageName())) return;
    try {
      Intent launch = ctx.getPackageManager().getLaunchIntentForPackage(ctx.getPackageName());
      if (launch != null) {
        launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_SINGLE_TOP
            | Intent.FLAG_ACTIVITY_CLEAR_TOP);
        ctx.startActivity(launch);
      }
    } catch (Exception ignored) {
    }
  }

  // ---------- pemeriksaan layar ----------

  private static void inspectScreen() {
    if (!running) return;
    AccessibilityService svc = service;
    if (svc == null) {
      finishError("Layanan aksesibilitas terputus.");
      return;
    }
    AccessibilityNodeInfo root;
    try {
      root = svc.getRootInActiveWindow();
    } catch (Exception e) {
      root = null;
    }
    if (root == null) {
      scheduleCheck(RETRY_DELAY_MS);
      return;
    }
    String pkg = root.getPackageName() == null ? "" : root.getPackageName().toString();
    if (!isInspectablePackage(pkg)) {
      scheduleCheck(RETRY_DELAY_MS);
      return;
    }
    long now = SystemClock.uptimeMillis();
    ArrayList<AccessibilityNodeInfo> nodes = collectNodes(root);
    ArrayList<Entry> entries = collectEntries(nodes);

    if (dialogPhase != DIALOG_NONE) {
      handleDialog(svc, nodes, now);
      return;
    }

    FieldResult ssidField = findField(entries, false);
    FieldResult passField = findField(entries, true);
    if (ssidField.value != null) ssid = ssidField.value;
    if (passField.value != null) password = passField.value;

    boolean pageHasHotspotFields = ssidField.labelNode != null || passField.labelNode != null;
    SwitchInfo sw = findHotspotSwitch(nodes, pageHasHotspotFields);
    if (sw == null) sw = findHotspotSwitch(nodes, false);

    if (sw != null) {
      hotspotOn = sw.checked;
      if (operation == OP_SYNC && !sw.checked) {
        hotspotOn = false;
        ssid = null;
        password = null;
        finishSuccess();
        return;
      }
      if (operation == OP_STOP) {
        if (!sw.checked) {
          finishSuccess();
          return;
        }
        if (canClickToggle(now)) {
          clickNode(svc, sw.node);
          markToggle(now);
          scheduleCheck(750);
          return;
        }
        if (now - toggleStartedAt > TOGGLE_STABLE_MS) {
          finishError("Hotspot gagal dimatikan otomatis. Matikan manual dari pengaturan hotspot.");
          return;
        }
        scheduleCheck(500);
        return;
      }

      if (operation == OP_START && !sw.checked) {
        if (canClickToggle(now)) {
          clickNode(svc, sw.node);
          markToggle(now);
          scheduleCheck(750);
          return;
        }
        if (now - toggleStartedAt > TOGGLE_STABLE_MS) {
          finishError("Hotspot gagal dinyalakan otomatis. Periksa apakah hotspot diizinkan perangkat/operator, lalu coba lagi.");
          return;
        }
        scheduleCheck(500);
        return;
      }

      // OP_START (sudah aktif) atau OP_SYNC: pastikan kredensial terbaca.
      if (ssid != null && password != null) {
        hotspotOn = true;
        finishSuccess();
        return;
      }
      if (password == null && passField.labelNode != null && !passwordDialogTried) {
        if (clickNode(svc, passField.labelNode)) {
          passwordDialogTried = true;
          readRetries = 0;
          startDialog(FIELD_PASS, now);
          scheduleCheck(650);
          return;
        }
      }
      if (ssid == null && ssidField.labelNode != null && !ssidDialogTried) {
        if (clickNode(svc, ssidField.labelNode)) {
          ssidDialogTried = true;
          readRetries = 0;
          startDialog(FIELD_SSID, now);
          scheduleCheck(650);
          return;
        }
      }
      if (readRetries < 2) {
        readRetries++;
        scheduleCheck(450);
        return;
      }
      hotspotOn = true;
      finishSuccess();
      return;
    }

    if (toggleClicked && !confirmClicked) {
      AccessibilityNodeInfo confirm = findConfirmButton(nodes);
      if (confirm != null && clickNode(svc, confirm)) {
        confirmClicked = true;
        scheduleCheck(750);
        return;
      }
    }

    AccessibilityNodeInfo nav = findNavNode(entries, HOTSPOT_NAV_TEXTS);
    if (nav == null) nav = findNavNode(entries, BROAD_NAV_TEXTS);
    if (nav != null && navClicks < 6 && now - lastNavAt > 850) {
      if (clickNode(svc, nav)) {
        navClicks++;
        lastNavAt = now;
        pageWaitStartedAt = now;
        scheduleCheck(850);
        return;
      }
    }

    if (now - pageWaitStartedAt > 1400 && scrollAttempts < 2 && navClicks == 0 && !toggleClicked) {
      AccessibilityNodeInfo scrollable = findScrollable(nodes);
      if (scrollable != null && performAction(scrollable, AccessibilityNodeInfo.ACTION_SCROLL_FORWARD)) {
        scrollAttempts++;
        pageWaitStartedAt = now;
        scheduleCheck(750);
        return;
      }
    }
    scheduleCheck(RETRY_DELAY_MS);
  }

  private static void startDialog(int field, long now) {
    dialogField = field;
    dialogPhase = DIALOG_OPENING;
    dialogStartedAt = now;
  }

  private static void handleDialog(AccessibilityService svc, ArrayList<AccessibilityNodeInfo> nodes, long now) {
    AccessibilityNodeInfo edit = findEditable(nodes);
    if (dialogPhase == DIALOG_OPENING) {
      if (edit != null) {
        String raw = textOf(edit);
        if (raw != null) {
          String cleaned = cleanValue(raw);
          if (dialogField == FIELD_PASS && isValidPassword(cleaned)) {
            password = cleaned;
          } else if (dialogField == FIELD_SSID && isValidSsid(cleaned)) {
            ssid = cleaned;
          }
        }
        dialogPhase = DIALOG_CLOSING;
        dialogStartedAt = now;
        try {
          svc.performGlobalAction(AccessibilityService.GLOBAL_ACTION_BACK);
        } catch (Exception ignored) {
        }
        scheduleCheck(450);
        return;
      }
      if (now - dialogStartedAt < 3000) {
        scheduleCheck(400);
        return;
      }
      dialogPhase = DIALOG_NONE;
      dialogField = FIELD_NONE;
      scheduleCheck(CHECK_DELAY_MS);
      return;
    }
    // DIALOG_CLOSING: pastikan dialog benar-benar tertutup sebelum lanjut membaca layar.
    if (edit != null && now - dialogStartedAt < 1600) {
      try {
        svc.performGlobalAction(AccessibilityService.GLOBAL_ACTION_BACK);
      } catch (Exception ignored) {
      }
      dialogStartedAt = now;
      scheduleCheck(380);
      return;
    }
    dialogPhase = DIALOG_NONE;
    dialogField = FIELD_NONE;
    scheduleCheck(CHECK_DELAY_MS);
  }

  private static boolean canClickToggle(long now) {
    if (toggleClicks == 0) return true;
    if (toggleClicks >= 3) return false;
    return now - lastClickAt > CLICK_GAP_MS;
  }

  private static void markToggle(long now) {
    toggleClicks++;
    if (toggleClicks == 1) {
      toggleClicked = true;
      toggleStartedAt = now;
    }
    lastClickAt = now;
  }

  // ---------- pembacaan pohon aksesibilitas ----------

  private static ArrayList<AccessibilityNodeInfo> collectNodes(AccessibilityNodeInfo root) {
    ArrayList<AccessibilityNodeInfo> out = new ArrayList<>();
    ArrayDeque<AccessibilityNodeInfo> stack = new ArrayDeque<>();
    stack.push(root);
    while (!stack.isEmpty() && out.size() < MAX_NODES) {
      AccessibilityNodeInfo node = stack.pop();
      if (node == null) continue;
      out.add(node);
      int count = node.getChildCount();
      for (int i = count - 1; i >= 0; i--) {
        AccessibilityNodeInfo child;
        try { child = node.getChild(i); } catch (Exception e) { child = null; }
        if (child != null) stack.push(child);
      }
    }
    return out;
  }

  private static ArrayList<Entry> collectEntries(ArrayList<AccessibilityNodeInfo> nodes) {
    ArrayList<Entry> out = new ArrayList<>();
    for (AccessibilityNodeInfo n : nodes) {
      String raw = textOf(n);
      if (raw != null && !raw.isEmpty()) out.add(new Entry(n, raw));
    }
    return out;
  }

  private static String textOf(AccessibilityNodeInfo node) {
    if (node == null) return null;
    CharSequence t = node.getText();
    String raw = t == null ? "" : t.toString().trim();
    if (raw.isEmpty()) {
      CharSequence d = node.getContentDescription();
      raw = d == null ? "" : d.toString().trim();
    }
    return raw.isEmpty() ? null : raw;
  }

  private static String normalize(String raw) {
    if (raw == null) return "";
    String s = WHITESPACE.matcher(raw.trim().toLowerCase(Locale.US)).replaceAll(" ");
    s = s.replace('\u2011', '-').replace('\u2013', '-').replace('\u2014', '-');
    while (s.endsWith(":") || s.endsWith(".") || s.endsWith(" ")) {
      s = s.substring(0, s.length() - 1);
    }
    return s.trim();
  }

  private static boolean isSsidLabel(String norm) {
    if (norm == null || norm.isEmpty() || norm.length() > 42) return false;
    if (norm.equals("ssid") || norm.equals("network name") || norm.equals("hotspot name")
        || norm.equals("nama hotspot") || norm.equals("nama jaringan")
        || norm.equals("nama jaringan hotspot") || norm.equals("nama titik akses")
        || norm.equals("nama titik hotspot") || norm.equals("wi-fi hotspot name")
        || norm.equals("wifi hotspot name")) return true;
    return norm.startsWith("ssid ") || norm.startsWith("ssid(") || norm.startsWith("ssid:")
        || norm.startsWith("hotspot name ") || norm.startsWith("hotspot name(")
        || norm.startsWith("hotspot name:")
        || norm.startsWith("nama hotspot ") || norm.startsWith("nama hotspot(")
        || norm.startsWith("nama hotspot:")
        || norm.startsWith("network name ") || norm.startsWith("network name:")
        || norm.startsWith("nama titik akses ") || norm.startsWith("nama jaringan hotspot ");
  }

  private static boolean isPassLabel(String norm) {
    if (norm == null || norm.isEmpty() || norm.length() > 36) return false;
    if (norm.equals("password") || norm.equals("sandi") || norm.equals("kata sandi")
        || norm.equals("passphrase") || norm.equals("hotspot password")
        || norm.equals("password hotspot") || norm.equals("sandi hotspot")
        || norm.equals("kata sandi hotspot") || norm.equals("kata sandi wi-fi")) return true;
    return norm.startsWith("password ") || norm.startsWith("password(")
        || norm.startsWith("password:") || norm.startsWith("sandi ")
        || norm.startsWith("sandi(") || norm.startsWith("sandi:")
        || norm.startsWith("kata sandi ") || norm.startsWith("kata sandi(")
        || norm.startsWith("kata sandi:") || norm.startsWith("hotspot password ")
        || norm.startsWith("hotspot password:") || norm.startsWith("password hotspot ");
  }

  private static boolean isAnyLabel(String norm) {
    return isSsidLabel(norm) || isPassLabel(norm);
  }

  private static boolean isIgnoreText(String norm) {
    for (String s : IGNORE_TEXTS) if (norm.equals(s)) return true;
    return false;
  }

  private static boolean isMask(String raw) {
    if (raw == null) return false;
    String s = raw.trim();
    if (s.length() < 2) return false;
    for (int i = 0; i < s.length(); i++) {
      char c = s.charAt(i);
      if (c == ' ' || c == '\t') continue;
      if (c == '\u2022' || c == '\u25cf' || c == '*' || c == '\u00b7'
          || c == '\u2026' || c == '\u2219' || c == '.') continue;
      return false;
    }
    return true;
  }

  private static String cleanValue(String raw) {
    if (raw == null) return null;
    String v = raw.trim();
    if (v.length() >= 2 && v.startsWith("\"") && v.endsWith("\"")) {
      v = v.substring(1, v.length() - 1).trim();
    }
    if (v.isEmpty() || v.toLowerCase(Locale.US).startsWith("<unknown")) return null;
    return v;
  }

  private static boolean isValidSsid(String raw) {
    if (raw == null) return false;
    String v = cleanValue(raw);
    if (v == null || v.isEmpty() || v.length() > 63) return false;
    if (isMask(v)) return false;
    String n = normalize(v);
    if (isAnyLabel(n) || isIgnoreText(n)) return false;
    if (n.startsWith("tidak berbagi") || n.startsWith("nonaktifkan hotspot")
        || n.startsWith("perangkat lainnya dapat terhubung") || n.startsWith("mengaktifkan ")
        || n.startsWith("sandi tidak disetel") || n.startsWith("gunakan hotspot")
        || n.startsWith("hotspot menyediakan") || n.startsWith("biaya data")
        || n.equals("tidak tersedia") || n.equals("tidak ada")) return false;
    return true;
  }

  private static boolean isValidPassword(String raw) {
    if (raw == null) return false;
    String v = cleanValue(raw);
    if (v == null || v.length() < 8 || v.length() > 63) return false;
    if (isMask(v)) return false;
    String n = normalize(v);
    if (isAnyLabel(n) || isIgnoreText(n)) return false;
    if (n.contains("tidak disetel") || n.contains("not set") || n.contains("minimum")
        || n.contains("minimal") || n.startsWith("gunakan ") || n.startsWith("password minimal")) return false;
    return true;
  }

  private static String valueAfterColon(String raw) {
    int i = raw.indexOf(':');
    if (i < 0) i = raw.indexOf('\uff1a');
    if (i < 0 || i >= raw.length() - 1) return null;
    return raw.substring(i + 1).trim();
  }

  private static FieldResult findField(ArrayList<Entry> entries, boolean passwordField) {
    FieldResult result = new FieldResult();
    for (int i = 0; i < entries.size(); i++) {
      Entry e = entries.get(i);
      if (!(passwordField ? isPassLabel(e.norm) : isSsidLabel(e.norm))) continue;
      if (result.labelNode == null) result.labelNode = e.node;
      String inline = valueAfterColon(e.raw);
      if (inline != null && !inline.isEmpty()) {
        if (isMask(inline)) result.masked = true;
        else if (passwordField ? isValidPassword(inline) : isValidSsid(inline)) {
          result.value = cleanValue(inline);
          return result;
        }
      }
      // Nilai biasanya ada di TextView ringkasan setelah judul baris.
      for (int j = i + 1; j < entries.size() && j <= i + 4; j++) {
        Entry next = entries.get(j);
        if (next.node == e.node) continue;
        if (isAnyLabel(next.norm)) break;
        if (isIgnoreText(next.norm)) continue;
        if (isMask(next.raw)) {
          result.masked = true;
          break;
        }
        if (passwordField ? isValidPassword(next.raw) : isValidSsid(next.raw)) {
          result.value = cleanValue(next.raw);
          return result;
        }
        // Teks lain yang bukan nilai (mis. keterangan) -> jangan ambil teks jauh.
        break;
      }
      AccessibilityNodeInfo parent = e.node.getParent();
      if (parent != null) {
        int count = parent.getChildCount();
        for (int c = 0; c < count; c++) {
          AccessibilityNodeInfo child;
          try { child = parent.getChild(c); } catch (Exception ex) { child = null; }
          if (child == null || child == e.node) continue;
          String raw = textOf(child);
          if (raw == null) continue;
          String n = normalize(raw);
          if (isAnyLabel(n) || isIgnoreText(n)) continue;
          if (isMask(raw)) {
            result.masked = true;
            continue;
          }
          if (passwordField ? isValidPassword(raw) : isValidSsid(raw)) {
            result.value = cleanValue(raw);
            return result;
          }
        }
      }
    }
    return result;
  }

  // ---------- sakelar & navigasi ----------

  private static final class SwitchInfo {
    final AccessibilityNodeInfo node;
    final boolean checked;

    SwitchInfo(AccessibilityNodeInfo node) {
      this.node = node;
      this.checked = node.isChecked();
    }
  }

  private static SwitchInfo findHotspotSwitch(ArrayList<AccessibilityNodeInfo> nodes, boolean pageHasFields) {
    SwitchInfo bestExplicit = null;
    int bestExplicitTop = Integer.MAX_VALUE;
    SwitchInfo bestFallback = null;
    int bestFallbackTop = Integer.MAX_VALUE;
    for (AccessibilityNodeInfo n : nodes) {
      if (!isSwitchNode(n)) continue;
      String cls = n.getClassName() == null ? "" : n.getClassName().toString();
      if (cls.contains("CheckBox")) continue;
      String ctx = contextOf(n);
      if (ctx.contains("usb") || ctx.contains("bluetooth") || ctx.contains("nfc")
          || ctx.contains("ethernet") || ctx.contains("otomatis") || ctx.contains("automatically")
          || ctx.contains("auto-off") || ctx.contains("auto off") || ctx.contains("auto turn off")
          || ctx.contains("airplane") || ctx.contains("pesawat") || ctx.contains("mobile data")
          || ctx.contains("data seluler") || ctx.contains("calling") || ctx.contains("hotspot 2.0")
          || ctx.contains("bagikan hotspot") || ctx.contains("share hotspot")) continue;
      Rect r = new Rect();
      n.getBoundsInScreen(r);
      int top = r.top;
      boolean explicit = ctx.contains("hotspot") || ctx.contains("tether");
      if (explicit) {
        if (top < bestExplicitTop) {
          bestExplicitTop = top;
          bestExplicit = new SwitchInfo(n);
        }
      } else if (pageHasFields) {
        boolean onlyOnOff = ctx.isEmpty() || ctx.equals("on") || ctx.equals("off")
            || ctx.equals("aktif") || ctx.equals("nonaktif") || ctx.equals("nyala")
            || ctx.equals("mati") || ctx.equals("hidup");
        if (onlyOnOff && top < bestFallbackTop) {
          bestFallbackTop = top;
          bestFallback = new SwitchInfo(n);
        }
      }
    }
    return bestExplicit != null ? bestExplicit : bestFallback;
  }

  private static boolean isSwitchNode(AccessibilityNodeInfo n) {
    if (n == null) return false;
    String cls = n.getClassName() == null ? "" : n.getClassName().toString();
    if (cls.contains("Switch") || cls.contains("Toggle") || cls.contains("CheckBox")) return true;
    return n.isCheckable();
  }

  private static String contextOf(AccessibilityNodeInfo node) {
    StringBuilder b = new StringBuilder();
    AccessibilityNodeInfo cur = node;
    int depth = 0;
    while (cur != null && depth < 3) {
      appendText(b, cur);
      int count = Math.min(cur.getChildCount(), 6);
      for (int i = 0; i < count; i++) {
        AccessibilityNodeInfo c;
        try { c = cur.getChild(i); } catch (Exception e) { c = null; }
        if (c != null && c != node) appendText(b, c);
      }
      try { cur = cur.getParent(); } catch (Exception e) { cur = null; }
      depth++;
    }
    return normalize(b.toString());
  }

  private static void appendText(StringBuilder b, AccessibilityNodeInfo n) {
    CharSequence t = n.getText();
    if (t != null) b.append(' ').append(t);
    CharSequence d = n.getContentDescription();
    if (d != null) b.append(' ').append(d);
  }

  private static AccessibilityNodeInfo findConfirmButton(ArrayList<AccessibilityNodeInfo> nodes) {
    for (AccessibilityNodeInfo n : nodes) {
      String raw = textOf(n);
      if (raw == null) continue;
      String norm = normalize(raw);
      for (String s : CONFIRM_TEXTS) {
        if (norm.equals(s)) {
          if (n.isClickable() && n.isEnabled()) return n;
          AccessibilityNodeInfo p = clickableAncestor(n);
          if (p != null) return p;
        }
      }
    }
    return null;
  }

  private static AccessibilityNodeInfo findNavNode(ArrayList<Entry> entries, String[] labels) {
    for (String label : labels) {
      for (Entry e : entries) {
        if (!e.norm.equals(label)) continue;
        AccessibilityNodeInfo clickable = clickableAncestor(e.node);
        if (clickable != null) return clickable;
      }
    }
    return null;
  }

  private static AccessibilityNodeInfo clickableAncestor(AccessibilityNodeInfo node) {
    AccessibilityNodeInfo cur = node;
    int depth = 0;
    while (cur != null && depth <= 6) {
      if (cur.isClickable() && cur.isEnabled()) return cur;
      try { cur = cur.getParent(); } catch (Exception e) { cur = null; }
      depth++;
    }
    return null;
  }

  private static AccessibilityNodeInfo findEditable(ArrayList<AccessibilityNodeInfo> nodes) {
    for (AccessibilityNodeInfo n : nodes) {
      String cls = n.getClassName() == null ? "" : n.getClassName().toString();
      if (n.isEditable() || cls.contains("EditText") || cls.contains("AutoCompleteTextView")) return n;
    }
    return null;
  }

  private static AccessibilityNodeInfo findScrollable(ArrayList<AccessibilityNodeInfo> nodes) {
    for (AccessibilityNodeInfo n : nodes) {
      if (n.isScrollable() && n.isEnabled()) return n;
    }
    return null;
  }

  private static boolean performAction(AccessibilityNodeInfo node, int action) {
    try {
      return node.performAction(action);
    } catch (Exception e) {
      return false;
    }
  }

  private static boolean clickNode(AccessibilityService svc, AccessibilityNodeInfo node) {
    if (node == null) return false;
    AccessibilityNodeInfo target = node;
    int depth = 0;
    while (target != null && depth <= 6) {
      if (target.isClickable() && target.isEnabled()) {
        if (performAction(target, AccessibilityNodeInfo.ACTION_CLICK)) return true;
        if (tapNode(svc, target)) return true;
        break;
      }
      try { target = target.getParent(); } catch (Exception e) { target = null; }
      depth++;
    }
    return tapNode(svc, node);
  }

  private static boolean tapNode(AccessibilityService svc, AccessibilityNodeInfo node) {
    if (node == null) return false;
    AccessibilityNodeInfo cur = node;
    int depth = 0;
    while (cur != null && depth < 4) {
      Rect bounds = new Rect();
      try { cur.getBoundsInScreen(bounds); } catch (Exception e) { return false; }
      if (bounds.width() > 0 && bounds.height() > 0) {
        Path path = new Path();
        path.moveTo(bounds.exactCenterX(), bounds.exactCenterY());
        GestureDescription gesture = new GestureDescription.Builder()
            .addStroke(new GestureDescription.StrokeDescription(path, 0L, 80L)).build();
        try {
          if (svc.dispatchGesture(gesture, null, null)) return true;
        } catch (Exception ignored) {
        }
        return false;
      }
      try { cur = cur.getParent(); } catch (Exception e) { cur = null; }
      depth++;
    }
    return false;
  }
}
