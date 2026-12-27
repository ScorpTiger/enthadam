package io.github.scorptiger.thadam;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import org.json.JSONObject;

/** Pause, Resume and Stop buttons on the map download notification. */
public class DlAction extends BroadcastReceiver {
    static final String PAUSE = "io.github.scorptiger.thadam.DL_PAUSE", RESUME = "io.github.scorptiger.thadam.DL_RESUME", STOP = "io.github.scorptiger.thadam.DL_STOP";

    @Override
    public void onReceive(Context c, Intent i) {
        String a = i.getAction();
        android.util.Log.i("DlQueue", "notification button: " + a + " running=" + DlQueue.running);
        if (PAUSE.equals(a)) { DlQueue.paused = true; cancelRunning(c); }
        else if (RESUME.equals(a)) { DlQueue.paused = false; if (!DlQueue.running) DlQueue.schedule(c); }
        else if (STOP.equals(a)) { DlQueue.stopAll = true; DlQueue.paused = false; cancelRunning(c); if (!DlQueue.running) DlQueue.stopPending(c); }
        MapDownloadJob.kick();
    }

    private static void cancelRunning(Context c) {
        for (JSONObject o : DlQueue.listAll(c)) if ("running".equals(o.optString("status"))) Downloader.cancelled.put("q:" + o.optString("path"), true);
    }
}
