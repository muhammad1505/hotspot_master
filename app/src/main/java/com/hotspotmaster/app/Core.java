package com.hotspotmaster.app;

import android.app.AlarmManager;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.drawable.Icon;
import android.net.TrafficStats;
import android.os.SystemClock;
import android.provider.Settings;
import java.net.Inet4Address;
import java.net.InetAddress;
import java.net.NetworkInterface;
import java.util.Enumeration;
import java.util.Locale;

/** Logika bersama: penyimpanan, alarm, notifikasi, penghitung kuota. Semua ringan dan tanpa service permanen. */
final class Core {
  private Core() {}

  static final String ACT_TIME = "com.hotspotmaster.app.TIME_LIMIT";
  static final String ACT_CHECK = "com.hotspotmaster.app.QUOTA_CHECK";
  static final String CH_LIMIT = "hm_limit";
  static final int REQ_TIME = 1, REQ_CHECK = 2, REQ_OPEN = 20, REQ_TETHER = 21;
  static final int NOTIF_TIME = 7, NOTIF_QUOTA = 8;
  /** Interval cek kuota: jarang saat masih aman, rapat saat sudah >=70%. */
  static final long CHECK_SLOW = 180_000L, CHECK_FAST = 60_000L;

  static SharedPreferences sp(Context c) {
    return c.getSharedPreferences("hm", Context.MODE_PRIVATE);
  }

  // ---------- format & statistik ----------

  static String fmt(long n) {
    if (n < 0) return "Tidak tersedia";
    if (n < 1048576L) return String.format(Locale.US, "%.0f KB", n / 1024.0);
    if (n < 1073741824L) return String.format(Locale.US, "%.1f MB", n / 1048576.0);
    return String.format(Locale.US, "%.2f GB", n / 1073741824.0);
  }

  /** Total byte seluler sejak perangkat menyala, atau -1 bila tidak didukung. */
  static long mobileTotal() {
    long rx = TrafficStats.getMobileRxBytes(), tx = TrafficStats.getMobileTxBytes();
    return (rx < 0 || tx < 0) ? -1 : rx + tx;
  }

  /**
   * Memperbarui pemakaian kuota secara akumulatif. Penghitung kernel kembali ke 0 saat reboot
   * (atau saat antarmuka seluler dibuat ulang), jadi selisih negatif dianggap reset.
   */
  static long updateUsed(Context c) {
    SharedPreferences p = sp(c);
    long used = p.getLong("usedBytes", 0);
    long cur = mobileTotal();
    if (cur < 0) return used;
    long last = p.getLong("lastTotal", -1);
    int boot = Settings.Global.getInt(c.getContentResolver(), Settings.Global.BOOT_COUNT, -1);
    int lastBoot = p.getInt("lastBoot", -1);
    if (cur == last && boot == lastBoot) return used; // tidak ada perubahan, hindari tulis disk
    long d = 0;
    if (last >= 0) d = (boot != lastBoot || cur < last) ? cur : cur - last;
    used += d;
    p.edit().putLong("usedBytes", used).putLong("lastTotal", cur).putInt("lastBoot", boot).apply();
    return used;
  }

  /** Perkiraan: antarmuka AP aktif (nama bervariasi per vendor). Tidak pernah dipakai untuk menyatakan "mati". */
  static boolean hotspotLikelyOn() {
    try {
      Enumeration<NetworkInterface> e = NetworkInterface.getNetworkInterfaces();
      while (e != null && e.hasMoreElements()) {
        NetworkInterface n = e.nextElement();
        if (!n.getName().matches("ap\\d+|wlan[1-9]|swlan\\d+|softap\\d+")) continue;
        if (!n.isUp()) continue;
        Enumeration<InetAddress> a = n.getInetAddresses();
        while (a.hasMoreElements()) {
          InetAddress ip = a.nextElement();
          if (ip instanceof Inet4Address && !ip.isLinkLocalAddress()) return true;
        }
      }
    } catch (Exception ignored) {
    }
    return false;
  }

  // ---------- QR Wi-Fi ----------

  /** Format QR Wi-Fi standar (WIFI:T:...;S:...;P:...;;) untuk dibagikan ke perangkat lain. */
  static String wifiQrPayload(String ssid, String pass) {
    boolean open = pass == null || pass.isEmpty();
    return "WIFI:T:" + (open ? "nopass" : "WPA") + ";S:" + escWifi(ssid) + ";"
        + (open ? "" : "P:" + escWifi(pass) + ";") + ";";
  }

  private static String escWifi(String s) {
    StringBuilder b = new StringBuilder(s.length() + 4);
    for (int i = 0; i < s.length(); i++) {
      char ch = s.charAt(i);
      if (ch == '\\' || ch == ';' || ch == ',' || ch == ':' || ch == '"') b.append('\\');
      b.append(ch);
    }
    return b.toString();
  }

  // ---------- alarm ----------

  private static PendingIntent alarmPi(Context c, String action, int req) {
    Intent i = new Intent(c, LimitReceiver.class).setAction(action);
    return PendingIntent.getBroadcast(c, req, i, PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
  }

  static void scheduleTime(Context c, long atWallClockMs) {
    AlarmManager am = c.getSystemService(AlarmManager.class);
    am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, atWallClockMs, alarmPi(c, ACT_TIME, REQ_TIME));
  }

  static void scheduleCheck(Context c, long delayMs) {
    AlarmManager am = c.getSystemService(AlarmManager.class);
    am.setExactAndAllowWhileIdle(AlarmManager.ELAPSED_REALTIME_WAKEUP,
        SystemClock.elapsedRealtime() + delayMs, alarmPi(c, ACT_CHECK, REQ_CHECK));
  }

  static void clearLimits(Context c) {
    AlarmManager am = c.getSystemService(AlarmManager.class);
    am.cancel(alarmPi(c, ACT_TIME, REQ_TIME));
    am.cancel(alarmPi(c, ACT_CHECK, REQ_CHECK));
    sp(c).edit().remove("endAt").remove("quotaBytes").remove("usedBytes").remove("lastTotal")
        .remove("lastBoot").remove("warned80").remove("quotaDone").apply();
    NotificationManager nm = c.getSystemService(NotificationManager.class);
    nm.cancel(NOTIF_TIME);
    nm.cancel(NOTIF_QUOTA);
  }

  // ---------- aksi saat alarm berbunyi ----------

  static void fireTime(Context c) {
    SharedPreferences p = sp(c);
    if (p.getLong("endAt", 0) <= 0) return; // sudah dihentikan pengguna
    p.edit().remove("endAt").apply();
    notifyAlert(c, NOTIF_TIME, "Batas waktu hotspot tercapai", "Matikan hotspot dari Pengaturan.");
  }

  static void checkQuota(Context c) {
    SharedPreferences p = sp(c);
    long quota = p.getLong("quotaBytes", 0);
    if (quota <= 0 || p.getBoolean("quotaDone", false)) return;
    long used = updateUsed(c);
    String info = fmt(used) + " dari " + fmt(quota);
    if (used >= quota) {
      p.edit().putBoolean("quotaDone", true).apply();
      notifyAlert(c, NOTIF_QUOTA, "Batas kuota tercapai", "Terpakai " + info + ". Matikan hotspot dari Pengaturan.");
      return;
    }
    if (used * 5 >= quota * 4 && !p.getBoolean("warned80", false)) {
      p.edit().putBoolean("warned80", true).apply();
      notifyAlert(c, NOTIF_QUOTA, "Kuota mencapai 80%", "Terpakai " + info + ".");
    }
    scheduleCheck(c, used * 10 >= quota * 7 ? CHECK_FAST : CHECK_SLOW);
  }

  /** Dipanggil setelah reboot / update aplikasi, karena alarm bisa hilang. */
  static void restore(Context c) {
    SharedPreferences p = sp(c);
    long end = p.getLong("endAt", 0);
    if (end > 0) {
      if (end > System.currentTimeMillis()) scheduleTime(c, end);
      else fireTime(c);
    }
    checkQuota(c);
  }

  // ---------- notifikasi ----------

  static void ensureChannel(Context c) {
    NotificationChannel ch = new NotificationChannel(CH_LIMIT, "Batas Hotspot", NotificationManager.IMPORTANCE_HIGH);
    c.getSystemService(NotificationManager.class).createNotificationChannel(ch);
  }

  static void notifyAlert(Context c, int id, String title, String text) {
    ensureChannel(c);
    int flags = PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE;
    int task = Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_SINGLE_TOP;
    PendingIntent open = PendingIntent.getActivity(c, REQ_OPEN,
        new Intent(c, MainActivity.class).addFlags(task), flags);
    PendingIntent tether = PendingIntent.getActivity(c, REQ_TETHER,
        new Intent(c, MainActivity.class).addFlags(task).putExtra(MainActivity.EXTRA_OPEN_TETHER, true), flags);
    Notification.Action act = new Notification.Action.Builder(
        Icon.createWithResource(c, android.R.drawable.ic_menu_manage), "Buka pengaturan hotspot", tether).build();
    Notification n = new Notification.Builder(c, CH_LIMIT)
        .setSmallIcon(android.R.drawable.stat_sys_warning)
        .setContentTitle(title)
        .setContentText(text)
        .setStyle(new Notification.BigTextStyle().bigText(text))
        .setCategory(Notification.CATEGORY_STATUS)
        .setContentIntent(open)
        .addAction(act)
        .setAutoCancel(true)
        .build();
    c.getSystemService(NotificationManager.class).notify(id, n);
  }
}
