package org.navgurukul.awaaz.record

import android.app.PendingIntent
import android.content.Intent
import android.os.Build
import android.service.quicksettings.TileService
import org.navgurukul.awaaz.MainActivity

/** "Record" in the phone's Quick Settings: opens Awaaz and starts recording at once (or shows the running one). */
class RecordTile : TileService() {
    override fun onClick() {
        val open = Intent(this, MainActivity::class.java).setAction(MainActivity.ACTION_RECORD)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        if (Build.VERSION.SDK_INT >= 34) {
            startActivityAndCollapse(PendingIntent.getActivity(this, 1, open, PendingIntent.FLAG_IMMUTABLE))
        } else {
            @Suppress("DEPRECATION") startActivityAndCollapse(open)
        }
    }
}
