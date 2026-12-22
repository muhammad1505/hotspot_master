package com.hotspotmaster.app;

import android.accessibilityservice.AccessibilityService;
import android.content.Intent;
import android.view.accessibility.AccessibilityEvent;

/** Layanan aksesibilitas yang hanya bekerja saat otomasi hotspot dijalankan dari aplikasi. */
public class HotspotAutoService extends AccessibilityService {
  @Override protected void onServiceConnected() {
    super.onServiceConnected();
    HotspotAuto.onServiceConnected(this);
  }

  @Override public void onAccessibilityEvent(AccessibilityEvent event) {
    HotspotAuto.onAccessibilityEvent(event);
  }

  @Override public void onInterrupt() { }

  @Override public boolean onUnbind(Intent intent) {
    HotspotAuto.onServiceDisconnected(this);
    return super.onUnbind(intent);
  }

  @Override public void onDestroy() {
    HotspotAuto.onServiceDisconnected(this);
    super.onDestroy();
  }
}
