package id.mireng.app;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

/**
 * Pemicu retry terjadwal (AlarmManager) dan setelah HP restart
 * (BOOT_COMPLETED): flush antrean lagi tanpa menunggu notifikasi
 * baru / aplikasi dibuka. Alarm inexact, jadi tidak butuh izin
 * exact-alarm; waktunya bisa bergeser beberapa menit oleh sistem.
 */
public class RetryReceiver extends BroadcastReceiver {
    @Override public void onReceive(Context ctx, Intent intent) {
        PaymentListener.flush(ctx);
        Health.checkQueueWarning(ctx);
        // Bila antrean masih ada sesudah flush ini (server masih mati),
        // flushLoop menjadwalkan alarm berikutnya sendiri.
        PaymentListener.scheduleRetryIfQueued(ctx);
    }
}
