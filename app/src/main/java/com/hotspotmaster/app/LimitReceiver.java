package com.hotspotmaster.app;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

/** Menerima alarm batas waktu/kuota dan broadcast boot. Kerjanya singkat, tanpa service. */
public class LimitReceiver extends BroadcastReceiver {
  @Override public void onReceive(Context c, Intent i) {
    String a = i.getAction();
    if (a == null) return;
    switch (a) {
      case Core.ACT_TIME: Core.fireTime(c); break;
      case Core.ACT_CHECK: Core.checkQuota(c); break;
      case Intent.ACTION_BOOT_COMPLETED:
      case Intent.ACTION_MY_PACKAGE_REPLACED: Core.restore(c); break;
      default: break;
    }
  }
}
