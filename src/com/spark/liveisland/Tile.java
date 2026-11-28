package com.spark.liveisland;

import android.content.Intent;
import android.service.quicksettings.TileService;

/** 快捷开关磁贴：一键开关原子岛通知。 */
public final class Tile extends TileService {
    @Override
    public void onStartListening() {
        super.onStartListening();
        refresh();
    }

    @Override
    public void onClick() {
        boolean v = !P.on(this, "enabled", true);
        P.prefs(this).edit().putBoolean("enabled", v).apply();
        refresh();
        KeepAlive.start(this);
    }

    private void refresh() {
        try {
            boolean v = P.on(this, "enabled", true);
            android.service.quicksettings.Tile t = getQsTile();
            if (t != null) {
                t.setState(v ? android.service.quicksettings.Tile.STATE_ACTIVE : android.service.quicksettings.Tile.STATE_INACTIVE);
                t.setLabel(v ? "原子岛通知 · 开" : "原子岛通知 · 关");
                t.updateTile();
            }
        } catch (Throwable ignored) {
        }
    }
}
