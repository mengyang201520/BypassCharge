package com.bypasscharge.tile;

import android.graphics.drawable.Icon;
import android.os.Handler;
import android.os.Looper;
import android.service.quicksettings.Tile;
import android.service.quicksettings.TileService;

import com.bypasscharge.R;
import com.bypasscharge.core.BypassController;

/** 控制中心磁贴：一键开关旁路（游戏中下拉通知栏也能点）。 */
public class BypassTileService extends TileService {

    private final Handler ui = new Handler(Looper.getMainLooper());

    @Override
    public void onTileAdded() {
        refreshAsync();
    }

    @Override
    public void onStartListening() {
        refreshAsync();
    }

    @Override
    public void onClick() {
        new Thread(() -> {
            int s = BypassController.state();
            int target = (s == BypassController.BYPASS) ? BypassController.NORMAL : BypassController.BYPASS;
            BypassController.setState(target);
            refresh();
        }, "tile-click").start();
    }

    private void refreshAsync() {
        new Thread(this::refresh, "tile-refresh").start();
    }

    private void refresh() {
        final int s = BypassController.state();
        ui.post(() -> {
            Tile t = getQsTile();
            if (t == null) return;
            boolean on = s == BypassController.BYPASS;
            t.setState(on ? Tile.STATE_ACTIVE : Tile.STATE_INACTIVE);
            t.setLabel(on ? "旁路 开" : "旁路 关");
            t.setIcon(Icon.createWithResource(this, R.drawable.ic_tile));
            t.updateTile();
        });
    }
}
