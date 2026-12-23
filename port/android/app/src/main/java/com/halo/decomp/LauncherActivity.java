package com.halo.decomp;

import android.Manifest;
import android.app.Activity;
import android.app.ActivityOptions;
import android.content.SharedPreferences;
import android.graphics.Typeface;
import android.widget.ScrollView;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.graphics.Color;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Environment;
import android.os.Handler;
import android.os.Looper;
import android.os.ParcelFileDescriptor;
import android.provider.Settings;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.TextView;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.OutputStream;
import java.nio.channels.FileChannel;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

/**
 * Starts the game once its data is in place.
 *
 * The game reads the Xbox game data (the folder holding maps/) from the
 * app's external files directory, /sdcard/Android/data/com.halo.decomp/files
 * (on the internal storage by default; the player can choose the SD card's
 * one instead, GameStorage).
 * If it is missing, this screen lets the player pick an Xbox disc image of
 * the game (.xiso or .iso, any version) with the system file picker, and
 * copies its maps folder there (XisoExtractor), as the desktop games do; or
 * they can push the maps folder with adb.
 *
 * Before the game starts, on an Adreno whose data folder lacks it, the
 * open-source Vulkan driver for its series is downloaded
 * (Updater.driverDownload), its progress on screen, so that the game finds
 * it when the player chooses it (Video Setup's VULKAN DRIVER lists it by its name). A failed download does not stop the game,
 * and "Skip" starts it at once.
 */
public class LauncherActivity extends Activity {
    private static final int PICK_IMAGE = 1;
    private static final int PROFILE_STORAGE = 2;
    private static final int MCC_IMPORT = 3;
    /** set by the "Import disc image" launcher shortcut: import even with data in place */
    static final String EXTRA_IMPORT = "com.halo.decomp.IMPORT";
    static final String EXTRA_PICK_IMAGE = "com.halo.decomp.PICK_IMAGE";
    /** set by the "Graphics" launcher shortcut: GraphicsActivity (OpenGL ES or Vulkan, and its driver) */
    static final String EXTRA_GRAPHICS = "com.halo.decomp.GRAPHICS";
    /** set by the in-game settings panel (Start+Select): show this screen even with the game data in place */
    static final String EXTRA_SETUP = "com.halo.decomp.SETUP";
    private static final String PREF_ALWAYS_SHOW = "always_show_setup";
    private boolean importRequested;
    /** the game this screen was opened from has been closed here: Play starts it again */
    private boolean gameClosedHere;

    private File dataRoot;
    private TextView status;
    private ProgressBar progress;
    private Button pick;
    private final Handler handler = new Handler(Looper.getMainLooper());

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        HaloActivity.makeDumpable();
        dataRoot = GameStorage.root(this);
        // created by the app, so that files pushed into it with adb stay
        // readable (a directory adb creates there belongs to the shell user)
        if (dataRoot != null)
            new File(dataRoot, "maps").mkdirs();
        passOnHardwareId();
        passOnInvite(getIntent());
        Updater.moveToVulkanDefault(dataRoot);
        if (getIntent() != null && getIntent().getBooleanExtra(EXTRA_GRAPHICS, false)) {
            startActivity(new Intent(this, GraphicsActivity.class));
            finish();
            return;
        }
        boolean explicitSetup = getIntent() != null && (getIntent().getBooleanExtra(EXTRA_IMPORT, false)
            || getIntent().getBooleanExtra(EXTRA_SETUP, false));
        // importRequested: this screen stays up instead of starting the game
        importRequested = explicitSetup || alwaysShowSetup();
        if (!explicitSetup && showFailedStart())
            return;
        if (haveData() && !importRequested) {
            startGameAfterDriver();
            return;
        }
        buildInterface();
        if (getIntent().getBooleanExtra(EXTRA_PICK_IMAGE, false)) {
            getIntent().removeExtra(EXTRA_PICK_IMAGE);
            handler.post(() -> { if (!isFinishing() && pick != null) pick.performClick(); });
        }
    }

    /**
     * An internet play invite link the app was opened with: the game
     * (port/linux/src/p2p.c) picks it up from join_link.txt, whether it is
     * starting now or already running.
     */
    private void passOnInvite(Intent intent) {
        if (intent == null || !Intent.ACTION_VIEW.equals(intent.getAction()) || intent.getData() == null
            || dataRoot == null)
            return;
        // written whole under another name, then renamed: the game never
        // reads it half written
        File partial = new File(dataRoot, "join_link.txt.tmp");
        try (OutputStream out = new FileOutputStream(partial)) {
            out.write(intent.getData().toString().getBytes("UTF-8"));
        } catch (java.io.IOException e) {
            // the link is lost; the player can copy it instead
            partial.delete();
            return;
        }
        if (!partial.renameTo(new File(dataRoot, "join_link.txt")))
            partial.delete();
    }

    /**
     * This device's ANDROID_ID (the app's own: one per app signing key and
     * user, until a factory reset), which native code cannot read: the game
     * (port/linux/src/p2p.c) hashes it from hardware_id.txt into the
     * hardware id a host it joins is told.
     */
    private void passOnHardwareId() {
        String id;

        if (dataRoot == null)
            return;
        try {
            id = Settings.Secure.getString(getContentResolver(), Settings.Secure.ANDROID_ID);
        } catch (RuntimeException e) {
            return;
        }
        if (id == null || id.isEmpty())
            return;
        File partial = new File(dataRoot, "hardware_id.txt.tmp");
        try (OutputStream out = new FileOutputStream(partial)) {
            out.write(id.getBytes("UTF-8"));
        } catch (java.io.IOException e) {
            partial.delete();
            return;
        }
        if (!partial.renameTo(new File(dataRoot, "hardware_id.txt")))
            partial.delete();
    }

    private boolean alwaysShowSetup() {
        return getSharedPreferences("launcher", MODE_PRIVATE).getBoolean(PREF_ALWAYS_SHOW, false);
    }

    private boolean haveData() {
        return dataRoot != null && new File(dataRoot, "maps/ui.map").isFile();
    }

    /** the app's language (Android 13+ per-app setting, else the device's) */
    private boolean isFrench() {
        java.util.Locale locale = getResources().getConfiguration().getLocales().get(0);
        return locale != null && "fr".equals(locale.getLanguage());
    }

    private String t(String french, String english) {
        return isFrench() ? french : english;
    }

    /**
     * When the game stopped at start-up (host_fatal), the reason is only in
     * the log, tag "halo" (for example "cannot load the game image"). An app
     * reads its own log lines, also those of its previous process: the
     * warnings and errors of a failed start not reported yet are shown here
     * and written to halo_log.txt next to the maps folder.
     */
    private boolean showFailedStart() {
        java.util.List<String> lines = new java.util.ArrayList<>();
        try {
            Process logcat = new ProcessBuilder("logcat", "-d", "-v", "epoch", "-s", "halo:V")
                .redirectErrorStream(true).start();
            try (java.io.BufferedReader reader = new java.io.BufferedReader(
                new java.io.InputStreamReader(logcat.getInputStream(), "UTF-8"))) {
                String line;
                while ((line = reader.readLine()) != null)
                    lines.add(line);
            }
        } catch (Exception e) {
            return false;
        }
        /* "  1727700000.123  1234  5678 F halo    : message" */
        String fatalPid = null;
        double fatalTime = 0;
        for (String line : lines) {
            String[] fields = line.trim().split("\\s+", 5);
            if (fields.length == 5 && fields[3].equals("F")) {
                try {
                    fatalTime = Double.parseDouble(fields[0]);
                    fatalPid = fields[1];
                } catch (NumberFormatException e) {
                    // not a log line
                }
            }
        }
        SharedPreferences preferences = getSharedPreferences("launcher", MODE_PRIVATE);
        if (fatalPid == null || fatalTime <= Double.parseDouble(preferences.getString("reported_failure", "0")))
            return false;
        preferences.edit().putString("reported_failure", Double.toString(fatalTime)).apply();

        StringBuilder report = new StringBuilder();
        for (String line : lines) {
            String[] fields = line.trim().split("\\s+", 5);
            if (fields.length == 5 && fields[1].equals(fatalPid) && "WEF".contains(fields[3]))
                report.append(fields[3]).append(' ').append(fields[4].replaceFirst("^halo\\s*:\\s*", ""))
                    .append('\n');
        }
        if (dataRoot != null) {
            try (OutputStream out = new FileOutputStream(new File(dataRoot, "halo_log.txt"))) {
                for (String line : lines)
                    out.write((line + "\n").getBytes("UTF-8"));
            } catch (java.io.IOException e) {
                // shown on screen anyway
            }
        }

        LinearLayout layout = new LinearLayout(this);
        layout.setOrientation(LinearLayout.VERTICAL);
        layout.setPadding(dp(32), dp(16), dp(32), dp(16));
        layout.setBackgroundColor(Color.rgb(12, 16, 20));
        TextView title = new TextView(this);
        title.setText(t("Le jeu s'est arrêté au démarrage", "The game stopped at start-up"));
        title.setTextColor(Color.WHITE);
        title.setTextSize(TypedValue.COMPLEX_UNIT_SP, 22);
        layout.addView(title);
        TextView where = new TextView(this);
        where.setText(t("Journal complet : ", "Full log: ")
            + (dataRoot != null ? new File(dataRoot, "halo_log.txt").getAbsolutePath() : "halo_log.txt"));
        where.setTextColor(Color.rgb(200, 205, 210));
        where.setPadding(0, dp(8), 0, dp(8));
        layout.addView(where);
        Button again = new Button(this);
        again.setText(t("Relancer le jeu", "Start the game again"));
        again.setOnClickListener(v -> {
            if (haveData())
                startGameAfterDriver();
            else
                buildInterface();
        });
        layout.addView(again, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT,
            LinearLayout.LayoutParams.WRAP_CONTENT));
        Button graphics = new Button(this);
        graphics.setText(t("Graphiques (OpenGL, Vulkan, pilote)", "Graphics (OpenGL, Vulkan, driver)"));
        graphics.setOnClickListener(v -> {
            startActivity(new Intent(this, GraphicsActivity.class));
            finish();
        });
        layout.addView(graphics, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT,
            LinearLayout.LayoutParams.WRAP_CONTENT));
        TextView details = new TextView(this);
        details.setText(report.length() > 0 ? report.toString() : t("(aucun détail)", "(no details)"));
        details.setTextColor(Color.rgb(230, 180, 160));
        details.setTypeface(Typeface.MONOSPACE);
        details.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        details.setTextIsSelectable(true);
        details.setPadding(0, dp(12), 0, 0);
        layout.addView(details);
        ScrollView scroll = new ScrollView(this);
        scroll.addView(layout);
        setContentView(scroll);
        again.requestFocus();
        return true;
    }

    /**
     * Sets game.language in config.toml (port/linux/src/port_config.c) to the
     * language of the maps installed: the game then also picks its
     * translated movies. The game adds the other settings to the file.
     */
    private void setGameLanguage(String language) {
        File config = new File(dataRoot, "config.toml");
        String setting = "language = \"" + language + "\"";
        java.util.List<String> lines = new java.util.ArrayList<>();
        try {
            if (config.isFile())
                lines = new java.util.ArrayList<>(java.nio.file.Files.readAllLines(config.toPath(),
                    java.nio.charset.StandardCharsets.UTF_8));
            int header = -1, existing = -1;
            boolean inGame = false;
            for (int index = 0; index < lines.size(); index++) {
                String line = lines.get(index).trim();
                if (line.startsWith("[")) {
                    inGame = line.equals("[game]");
                    if (inGame)
                        header = index;
                } else if (inGame && line.matches("language\\s*=.*")) {
                    existing = index;
                }
            }
            if (existing >= 0) {
                lines.set(existing, setting);
            } else if (header >= 0) {
                lines.add(header + 1, setting);
            } else {
                lines.add("");
                lines.add("[game]");
                lines.add(setting);
            }
            java.nio.file.Files.write(config.toPath(), lines, java.nio.charset.StandardCharsets.UTF_8);
        } catch (java.io.IOException e) {
            // the game keeps its current language
        }
    }

    private boolean gameStarted;
    private boolean profileStorageAsked;

    private void startGame() {
        if (gameStarted)
            return;
        Updater.migrateLegacyDriver(dataRoot);
        if (!profileFolderReady())
            return;
        gameStarted = true;
        MenuTranslation.sync(this, dataRoot);
        // Keep one task and reuse its game when an invite or shortcut opens
        // this launcher over it. The process remains separate for the guest.
        Intent game = new Intent(this, HaloActivity.class);
        game.addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP | Intent.FLAG_ACTIVITY_NO_ANIMATION);
        startActivity(game, ActivityOptions.makeCustomAnimation(this, 0, 0).toBundle());
        finish();
        overridePendingTransition(0, 0);
    }

    /* ---------- a profiled run's folder (debug.profile_run) */

    /**
     * The run's profile folder made and named for the game, when the settings ask for one; false while storage is
     * being asked for (Android 9 and 10: the answer starts the game, whatever it is).
     */
    private boolean profileFolderReady() {
        File config = dataRoot != null ? new File(dataRoot, "config.toml") : null;
        File named = dataRoot != null ? new File(dataRoot, "profile_folder.txt") : null;
        String value = config != null && config.isFile() ? Updater.readSetting(config, "debug", "profile_run") : null;

        if (named == null)
            return true;
        named.delete();
        if (value == null || !value.startsWith("true"))
            return true;
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R
            && checkSelfPermission(Manifest.permission.WRITE_EXTERNAL_STORAGE) != PackageManager.PERMISSION_GRANTED
            && !profileStorageAsked) {
            profileStorageAsked = true;
            requestPermissions(new String[] { Manifest.permission.WRITE_EXTERNAL_STORAGE }, PROFILE_STORAGE);
            return false;
        }
        String stamp = new SimpleDateFormat("ddMMyyyy_HHmmss", Locale.US).format(new Date());
        File folder = new File(new File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS),
            "halo_profiles"), stamp);
        // (not made: the game makes one in the data folder, and its log says so)
        if (!folder.mkdirs() && !folder.isDirectory())
            return true;
        String text = "Halo for Android, build " + BuildConfig.HALO_BUILD_NUMBER + " (" + BuildConfig.VERSION_NAME + ")\n"
            + "started " + stamp + "\n"
            + "phone: " + Build.MANUFACTURER + " " + Build.MODEL + " (" + Build.DEVICE + ")\n"
            + "android: " + Build.VERSION.RELEASE + " (API " + Build.VERSION.SDK_INT + ")\n"
            + (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S ? "soc: " + Build.SOC_MANUFACTURER + " " + Build.SOC_MODEL + "\n" : "")
            + "abis: " + String.join(", ", Build.SUPPORTED_ABIS) + "\n";
        try (OutputStream out = new FileOutputStream(new File(folder, "run.txt"))) {
            out.write(text.getBytes("UTF-8"));
        } catch (java.io.IOException e) {
            return true;
        }
        copyFile(config, new File(folder, "config.toml"));
        try (OutputStream out = new FileOutputStream(named)) {
            out.write(folder.getAbsolutePath().getBytes("UTF-8"));
        } catch (java.io.IOException e) {
            named.delete();
        }
        return true;
    }

    private static void copyFile(File from, File to) {
        try (FileInputStream in = new FileInputStream(from); FileOutputStream out = new FileOutputStream(to)) {
            byte[] buffer = new byte[65536];
            int got;

            while ((got = in.read(buffer)) > 0)
                out.write(buffer, 0, got);
        } catch (java.io.IOException e) {
            // (the settings are in the game's log too)
        }
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, String[] permissions, int[] results) {
        super.onRequestPermissionsResult(requestCode, permissions, results);
        if (requestCode == PROFILE_STORAGE)
            startGame();
    }

    /* ---------- the Vulkan driver, before the game */

    private boolean driverStarted;

    /** the game started once this phone's driver is downloaded, when it has one and lacks it */
    private void startGameAfterDriver() {
        if (driverStarted)
            return;
        driverStarted = true;
        if (Updater.driverReady(dataRoot)) {
            startGame();
            return;
        }
        new Thread(() -> {
            Updater.Choice choice = Updater.driverChoose(dataRoot);

            if (choice == null || choice.driver == null || Updater.driverPresent(dataRoot, choice.driver)) {
                handler.post(this::startGame);
                return;
            }
            handler.post(() -> buildDriverInterface(choice));
            try {
                Updater.driverDownload(dataRoot, choice.driver, choice.gpu, (received, total) -> report(
                    t("Téléchargement du pilote… (", "Downloading the driver… (") + (received >> 10)
                        + t(" sur ", " of ") + (total >> 10) + t(" Ko)", " KB)"),
                    total > 0 ? (int) (received * 1000 / total) : 0));
                handler.post(this::startGame);
            } catch (Exception exception) {
                report(t("Impossible de télécharger le pilote : ", "The driver could not be downloaded: ") + exception.getMessage()
                    + t("\nLe jeu va démarrer. Le téléchargement sera réessayé au prochain lancement.",
                        "\nStarting the game. The download is tried again at the next start."), -1);
                handler.postDelayed(this::startGame, 3000);
            }
        }, "driver download").start();
    }

    private void buildDriverInterface(Updater.Choice choice) {
        if (gameStarted) return;
        setupUi = new HaloSettingsUi(this, t("PARAMÈTRES", "SETTINGS"),
            t("Halo: Combat Evolved · configuration Android", "Halo: Combat Evolved · Android setup"),
            t("Passer et jouer", "Skip and play"), this::startGame);
        setupUi.current.setText("TURNIP · ADRENO");
        setupUi.heading(t("PRÉPARATION", "PREPARING"), t("Pilote Vulkan", "Vulkan driver"), choice.gpu);
        setupUi.content.addView(setupUi.label(t("Téléchargement du pilote Turnip adapté à cette console. "
            + "Il sera disponible dans la rubrique Pilotes. Vous pouvez jouer avec le pilote système pendant ce téléchargement.",
            "Downloading the Turnip driver for this console. It will be available under Drivers. You can play using the system driver while it downloads."), 14, HaloSettingsUi.MUTED));
        progress = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
        progress.setProgressTintList(android.content.res.ColorStateList.valueOf(HaloSettingsUi.CYAN));
        progress.setMax(1000);
        setupUi.content.addView(progress, new LinearLayout.LayoutParams(-1, setupUi.dp(32)));
        status = setupUi.status;
        status.setText(t("Connexion…", "Connecting…"));
        setupUi.primary.post(setupUi.primary::requestFocusFromTouch);
    }

    private int dp(float value) {
        return (int) TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, value,
            getResources().getDisplayMetrics());
    }

    private HaloSettingsUi setupUi;

    private boolean gameRunning() {
        android.app.ActivityManager manager = (android.app.ActivityManager) getSystemService(ACTIVITY_SERVICE);
        java.util.List<android.app.ActivityManager.RunningAppProcessInfo> processes = manager.getRunningAppProcesses();
        if (processes != null)
            for (android.app.ActivityManager.RunningAppProcessInfo process : processes)
                if (process.processName.equals(getPackageName() + ":game"))
                    return true;
        return false;
    }

    /**
     * File actions (data location, disc image, MCC maps) while the game runs: after a confirmation the
     * game is closed, and the action then goes on by itself; Play starts the game again afterwards.
     */
    private void whenGameClosed(Runnable action) {
        if (!gameRunning()) {
            action.run();
            return;
        }
        new android.app.AlertDialog.Builder(this)
            .setTitle(t("Fermer le jeu ?", "Close the game?"))
            .setMessage(t("Le jeu va se fermer pour appliquer ce changement. La progression non sauvegardée sera perdue. "
                    + "Le jeu sera relancé automatiquement une fois l'opération réussie.",
                "The game will close to apply this change. Unsaved progress will be lost. "
                    + "The game starts again by itself once the operation succeeds."))
            .setPositiveButton(android.R.string.ok, (dialog, which) -> closeGame(action))
            .setNegativeButton(android.R.string.cancel, null)
            .show();
    }

    /**
     * After a file action that succeeded with the game closed for it: a short result and a countdown, then the
     * game starts again; "Stay in setup" cancels that.
     */
    private void offerRelaunch(String result) {
        if (!gameClosedHere || isFinishing() || isDestroyed() || !haveData())
            return;
        final String message = result;
        final int[] left = {3};
        final android.app.AlertDialog dialog = new android.app.AlertDialog.Builder(this)
            .setTitle(t("Opération terminée", "Done"))
            .setMessage(message + " " + t("Le jeu redémarre dans 3 s.", "The game restarts in 3 s."))
            .setNegativeButton(t("Rester dans la configuration", "Stay in setup"), null)
            .setCancelable(true)
            .create();
        final Runnable[] tick = new Runnable[1];
        tick[0] = () -> {
            if (!dialog.isShowing() || isFinishing() || isDestroyed())
                return;
            if (--left[0] <= 0) {
                dialog.dismiss();
                startGameAfterDriver();
            } else {
                dialog.setMessage(message + " " + t("Le jeu redémarre dans " + left[0] + " s.",
                    "The game restarts in " + left[0] + " s."));
                handler.postDelayed(tick[0], 1000);
            }
        };
        dialog.setOnShowListener(d -> handler.postDelayed(tick[0], 1000));
        dialog.show();
    }

    private void closeGame(Runnable action) {
        status.setText(t("Fermeture du jeu…", "Closing the game…"));
        sendBroadcast(new Intent(HaloActivity.ACTION_QUIT).setPackage(getPackageName()));
        final long deadline = android.os.SystemClock.uptimeMillis() + 15000;
        handler.post(new Runnable() {
            @Override public void run() {
                if (isFinishing() || isDestroyed())
                    return;
                if (!gameRunning()) {
                    gameClosedHere = true;
                    buildInterface();
                    action.run();
                } else if (android.os.SystemClock.uptimeMillis() > deadline) {
                    status.setText(t("Le jeu ne s'est pas fermé. Fermez-le puis réessayez.",
                        "The game did not close. Close it and try again."));
                } else {
                    handler.postDelayed(this, 200);
                }
            }
        });
    }

    private void buildInterface() {
        boolean fromGame = !gameClosedHere && getIntent().getBooleanExtra(GraphicsActivity.EXTRA_FROM_GAME, false);
        setupUi = new HaloSettingsUi(this, t("PARAMÈTRES", "SETTINGS"),
            t("Halo: Combat Evolved · configuration Android", "Halo: Combat Evolved · Android setup"),
            fromGame ? t("B  Reprendre", "B  Resume") : t("Lancer le jeu", "Start game"), () -> {
                if (fromGame) finish();
                else if (haveData()) startGameAfterDriver();
            });
        setupUi.current.setText(haveData() ? t("DONNÉES PRÊTES", "DATA READY") : t("INSTALLATION REQUISE", "SETUP REQUIRED"));
        setupUi.primary.setEnabled(fromGame || haveData());
        setupUi.tab(1, t("Jeu et données", "Game data"), true, () -> {});
        String[] categories = {t("Graphismes", "Graphics"), t("Pilotes", "Drivers"), t("Affichage", "Display")};
        for (int i = 0; i < categories.length; i++) {
            final int page = i + 1;
            setupUi.tab(i + 2, categories[i], false, () -> {
                if (pick != null && !pick.isEnabled()) return;
                startActivity(new Intent(this, GraphicsActivity.class).putExtra("settings_page", page)
                    .putExtra(GraphicsActivity.EXTRA_FROM_GAME, fromGame));
            });
        }
        setupUi.heading(t("INSTALLATION", "INSTALLATION"), t("Jeu et données", "Game data"),
            haveData() ? t("Vos fichiers Halo sont prêts. Vous pouvez jouer ou importer un autre disque.",
                "Your Halo files are ready. Play now or import another disc.")
                : t("Installez les données de votre disque Xbox pour jouer.", "Install your Xbox disc data to play."));
        pick = setupUi.row(t("Importer le jeu", "Import game data"),
            t("Choisir une image disque · .iso / .xiso", "Choose a disc image · .iso / .xiso"), false, "", () -> {
                whenGameClosed(() -> {
                    Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT);
                    intent.addCategory(Intent.CATEGORY_OPENABLE);
                    intent.setType("*/*");
                    startActivityForResult(intent, PICK_IMAGE);
                });
            });
        setupUi.row(t("Importer des cartes MCC", "Import MCC maps"),
                t("Cartes de The Master Chief Collection", "Maps from The Master Chief Collection"), false, "",
                () -> whenGameClosed(() -> startActivityForResult(new Intent(this, MccImportActivity.class), MCC_IMPORT)));
        final Button[] always = new Button[1];
        always[0] = setupUi.row(t("Toujours afficher cet écran au démarrage", "Always show this screen at start"),
            alwaysShowSetup() ? t("Activé", "On") : t("Désactivé", "Off"), alwaysShowSetup(), "", () -> {
                boolean on = !alwaysShowSetup();
                getSharedPreferences("launcher", MODE_PRIVATE).edit().putBoolean(PREF_ALWAYS_SHOW, on).apply();
                always[0].setSelected(on);
                always[0].setText(t("Toujours afficher cet écran au démarrage", "Always show this screen at start")
                    + "\n" + (on ? t("Activé", "On") : t("Désactivé", "Off")));
            });
        setupUi.row(t("Emplacement des données", "Data location"),
                dataRoot != null ? dataRoot.getAbsolutePath() : "", false, "", () -> whenGameClosed(this::chooseStorage));
        TextView description = setupUi.label(t("Tous les disques Xbox de Halo: Combat Evolved sont pris en charge. "
            + "L’import copie les fichiers dans le stockage de l’application (environ 1,8 Go). Vous pourrez ensuite retirer l’image disque.",
            "All Xbox Halo: Combat Evolved discs are supported. Import copies the files into the app's storage (about 1.8 GB). You can remove the disc image afterwards."), 13, HaloSettingsUi.MUTED);
        description.setPadding(0, setupUi.dp(10), 0, setupUi.dp(14));
        setupUi.content.addView(description);
        setupUi.content.addView(setupUi.label(t("VERSION EUROPÉENNE", "EUROPEAN EDITION"), 10, HaloSettingsUi.CYAN));
        setupUi.content.addView(setupUi.label(t("Les fichiers français des dossiers maps_fr sont reconnus automatiquement.",
            "French files in maps_fr folders are detected automatically."), 12, HaloSettingsUi.MUTED));
        progress = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
        progress.setProgressTintList(android.content.res.ColorStateList.valueOf(HaloSettingsUi.CYAN));
        progress.setMax(1000);
        progress.setVisibility(View.GONE);
        setupUi.content.addView(progress, new LinearLayout.LayoutParams(-1, setupUi.dp(16)));
        status = setupUi.status;
        status.setText(t("A  Choisir     L1 / R1  Rubriques     B  Retour", "A  Select     L1 / R1  Categories     B  Back"));
        setupUi.content.post(setupUi::focusContent);
    }

    /**
     * Lets the player pick the volume (internal storage, SD card) that holds
     * the game's data folder, with each one's free space. Data already
     * imported stays where it is: it is not moved.
     */
    private void chooseStorage() {
        final java.util.List<GameStorage.Volume> volumes = GameStorage.volumes(this);
        String[] labels = new String[volumes.size()];
        int current = 0;

        for (int index = 0; index < labels.length; index++) {
            GameStorage.Volume volume = volumes.get(index);

            labels[index] = (volume.internal ? t("Stockage interne", "Internal storage")
                : t("Carte SD / USB", "SD card / USB") + (labels.length > 2 ? " " + index : ""))
                + " - " + t("libre : ", "free: ") + (volume.free >> 20) / 1024.0 + " " + t("Go", "GB");
            if (volume.dir.equals(dataRoot))
                current = index;
        }
        new android.app.AlertDialog.Builder(this)
            .setTitle(t("Emplacement des données du jeu", "Where the game data is installed"))
            .setSingleChoiceItems(labels, current, (dialog, which) -> {
                dialog.dismiss();
                GameStorage.choose(this, volumes.get(which).dir);
                dataRoot = GameStorage.root(this);
                new File(dataRoot, "maps").mkdirs();
                passOnHardwareId();
                if (haveData() && !importRequested)
                    startGameAfterDriver();
                else {
                    buildInterface();
                    offerRelaunch(t("Emplacement des données changé.", "Data location changed."));
                }
            })
            .setNegativeButton(android.R.string.cancel, null)
            .show();
    }

    @Override public boolean dispatchKeyEvent(android.view.KeyEvent event) {
        return (setupUi != null && setupUi.key(event)) || super.dispatchKeyEvent(event);
    }

    @Override public boolean onGenericMotionEvent(android.view.MotionEvent event) {
        return (setupUi != null && setupUi.motion(event)) || super.onGenericMotionEvent(event);
    }

    @Override
    protected void onResume() {
        super.onResume();
        // data pushed with adb while this screen was open
        if (pick != null && pick.isEnabled() && haveData() && !importRequested)
            startGameAfterDriver();
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode == MCC_IMPORT) {
            if (resultCode == RESULT_OK)
                offerRelaunch(t("Cartes MCC installées.", "MCC maps installed."));
            return;
        }
        if (requestCode != PICK_IMAGE || resultCode != RESULT_OK || data == null || data.getData() == null)
            return;
        Uri image = data.getData();
        pick.setEnabled(false);
        progress.setVisibility(View.VISIBLE);
        status.setText(t("Lecture de l'image disque...", "Reading the disc image..."));
        new Thread(() -> importImage(image)).start();
    }

    private void report(String text, int permille) {
        handler.post(() -> {
            if (status != null)
                status.setText(text);
            if (permille >= 0 && progress != null)
                progress.setProgress(permille);
        });
    }

    private void fail(String text) {
        handler.post(() -> {
            status.setText(text);
            progress.setVisibility(View.GONE);
            pick.setEnabled(true);
            pick.requestFocus();
        });
    }

    /**
     * the game's language for the maps upstream's extractor installs: on a
     * European disc it takes maps_xx for the device's language
     * (XisoExtractor), so game.language follows the device ("" for English
     * and the languages the game has none of); the French PC menus
     * (MenuTranslation) need it
     */
    private static String deviceGameLanguage() {
        String language = java.util.Locale.getDefault().getLanguage();
        return java.util.Arrays.asList("ja", "de", "fr", "es", "it").contains(language) ? language : "";
    }

    private void importImage(Uri image) {
        try (ParcelFileDescriptor descriptor = getContentResolver().openFileDescriptor(image, "r")) {
            if (descriptor == null)
                throw new java.io.IOException("the file could not be opened");
            try (FileInputStream in = new FileInputStream(descriptor.getFileDescriptor())) {
                FileChannel channel = in.getChannel();

                XisoExtractor.extractMaps(channel, dataRoot,
                    (file, done, total) -> report(t("Extraction de maps/", "Extracting maps/") + file + " ("
                        + (done >> 20) + t(" sur ", " of ") + (total >> 20) + t(" Mo)", " MB)"),
                        total > 0 ? (int) (done * 1000 / total) : 0));
                setGameLanguage(deviceGameLanguage());
            }
            handler.post(() -> {
                if (haveData() && gameClosedHere) {
                    progress.setVisibility(View.GONE);
                    pick.setEnabled(true);
                    status.setText(t("Image disque importée.", "Disc image imported."));
                    offerRelaunch(t("Image disque importée.", "Disc image imported."));
                } else if (haveData()) {
                    startGameAfterDriver();
                } else {
                    fail("The extraction finished but maps/ui.map is missing.");
                }
            });
        } catch (XisoExtractor.ExtractException exception) {
            fail(exception.getMessage());
        } catch (Exception exception) {
            fail("Extracting failed: " + exception.getMessage());
        }
    }
}
