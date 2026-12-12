package dev.foldlauncher;

import android.service.quicksettings.Tile;
import android.service.quicksettings.TileService;
import android.widget.Toast;

abstract class HomePaneTile extends TileService {
    abstract int side();

    @Override public void onStartListening() {
        super.onStartListening();
        Tile tile = getQsTile();
        if (tile == null) return;
        boolean ready = PaneClient.available();
        tile.setState(ready ? Tile.STATE_ACTIVE : Tile.STATE_INACTIVE);
        tile.setSubtitle(ready ? "Minimise this half" : "Set up in Pane controls");
        tile.updateTile();
    }

    @Override public void onClick() {
        super.onClick();
        if (isLocked()) { unlockAndRun(this::minimise); return; }
        minimise();
    }

    private void minimise() {
        PaneClient.minimise(getApplicationContext(), side(), message -> {
            Toast.makeText(getApplicationContext(), message, Toast.LENGTH_LONG).show();
            onStartListening();
        });
    }
}
