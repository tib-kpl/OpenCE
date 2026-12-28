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

    /**
     * A game played on another volume has its saves and settings there, not in
     * the chosen volume's folder, where the game would start a new profile.
     * When the chosen volume holds no played game (no save/z/lastprof.txt),
     * copy the most recently played other volume's save folder and config.toml
     * to it. A copy, never a move, and not the maps: they stay where they are
     * (the game's cache*.map are rebuilt, the maps extracted from the ISO).
     * Returns whether something was copied.
     */
    static boolean carryPlayerFiles(Context context) {
        File root = root(context);

        if (root == null || new File(root, "save/z/lastprof.txt").isFile())
            return false;
        File from = null;

        for (Volume volume : volumes(context)) {
            File mark = new File(volume.dir, "save/z/lastprof.txt");

            if (volume.dir.equals(root) || !mark.isFile())
                continue;
            if (from == null || mark.lastModified() > new File(from, "save/z/lastprof.txt").lastModified())
                from = volume.dir;
        }
        if (from == null)
            return false;
        try {
            File config = new File(root, "config.toml");

            if (config.isFile() && new File(from, "config.toml").isFile()) {
                File backup = new File(root, "config.toml.before-copy");

                if (!backup.exists())
                    copy(config, backup);
            }
            copyTree(new File(from, "save"), new File(root, "save"));
            if (new File(from, "config.toml").isFile())
                copy(new File(from, "config.toml"), config);
            return true;
        } catch (java.io.IOException e) {
            android.util.Log.w("halo", "storage: could not carry the saves from " + from + ": " + e);
            return false;
        }
    }

    private static void copyTree(File from, File to) throws java.io.IOException {
        File[] children = from.listFiles();

        if (children == null)
            return;
        if (!to.isDirectory() && !to.mkdirs())
            throw new java.io.IOException("cannot make " + to);
        for (File child : children) {
            File target = new File(to, child.getName());

            if (child.isDirectory())
                copyTree(child, target);
            else if (!child.getName().matches("cache\\d+\\.map"))
                copy(child, target);
        }
    }

    private static void copy(File from, File to) throws java.io.IOException {
        File temporary = new File(to.getParentFile(), to.getName() + ".part");

        try (java.io.InputStream in = new java.io.FileInputStream(from);
             java.io.OutputStream out = new java.io.FileOutputStream(temporary)) {
            byte[] buffer = new byte[65536];
            int count;

            while ((count = in.read(buffer)) > 0)
                out.write(buffer, 0, count);
        }
        if (!temporary.renameTo(to)) {
            to.delete();
            if (!temporary.renameTo(to))
                throw new java.io.IOException("cannot write " + to);
        }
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
