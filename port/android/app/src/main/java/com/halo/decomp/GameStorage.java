package com.halo.decomp;

import android.content.Context;
import android.content.SharedPreferences;
import android.os.Environment;

import java.io.File;
import java.util.ArrayList;
import java.util.List;

/**
 * Where the game's data folder is: the app's own folder
 * Android/data/&lt;package&gt;/files on the internal storage (the default) or
 * on an SD card or USB volume, as the player chose in the launcher. The
 * game data, the saves, config.toml and the logs all live in it.
 *
 * The native host (host_main.c) reads the same folder from the environment
 * variable HALO_EXTERNAL_ROOT, set by exportToNative before it starts.
 */
final class GameStorage {
    private static final String PREFERENCES = "launcher";
    private static final String KEY = "storage_dir";

    /** one volume's app folder */
    static final class Volume {
        final File dir;
        final boolean internal;
        final long free;

        Volume(File dir, boolean internal) {
            this.dir = dir;
            this.internal = internal;
            this.free = dir.getUsableSpace();
        }
    }

    private GameStorage() {
    }

    /** the mounted volumes' app folders: the internal one first, then the SD cards and USB drives */
    static List<Volume> volumes(Context context) {
        List<Volume> list = new ArrayList<>();
        File[] dirs = context.getExternalFilesDirs(null);

        for (int index = 0; dirs != null && index < dirs.length; index++) {
            File dir = dirs[index];

            if (dir == null || !Environment.MEDIA_MOUNTED.equals(Environment.getExternalStorageState(dir)))
                continue;
            if (!dir.isDirectory() && !dir.mkdirs())
                continue;
            list.add(new Volume(dir, index == 0));
        }
        return list;
    }

    /** the game's data folder: the chosen volume's, else the internal one (also when the chosen one is not mounted) */
    static File root(Context context) {
        String chosen = context.getSharedPreferences(PREFERENCES, Context.MODE_PRIVATE).getString(KEY, null);

        if (chosen != null) {
            for (Volume volume : volumes(context)) {
                if (volume.dir.getAbsolutePath().equals(chosen))
                    return volume.dir;
            }
        }
        return context.getExternalFilesDir(null);
    }

    /** remembers the volume (committed at once: the game's process reads it) */
    static void choose(Context context, File dir) {
        SharedPreferences.Editor editor = context.getSharedPreferences(PREFERENCES, Context.MODE_PRIVATE).edit();

        editor.putString(KEY, dir.getAbsolutePath());
        editor.commit();
    }

    /** tells the native host the data folder, before its library is loaded */
    static void exportToNative(Context context) {
        File root = root(context);

        if (root == null)
            return;
        try {
            android.system.Os.setenv("HALO_EXTERNAL_ROOT", root.getAbsolutePath(), true);
        } catch (android.system.ErrnoException e) {
            // the host falls back to SDL's external storage path
        }
    }
}
