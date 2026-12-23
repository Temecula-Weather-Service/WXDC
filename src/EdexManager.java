import java.util.prefs.Preferences;

public final class EdexManager {

    public static final String DEFAULT_SERVER = "edex-cloud.unidata.ucar.edu";

    private static final Preferences PREFS = Preferences.userRoot().node("WeatherDataControl/edex");

    private static final String KEY_ENABLED = "enabled";
    private static final String KEY_SERVER = "server";

    private EdexManager() {}

    public static boolean isEnabled() {
        return PREFS.getBoolean(KEY_ENABLED, false);
    }

    public static void setEnabled(boolean enabled) {
        PREFS.putBoolean(KEY_ENABLED, enabled);
        flush();
    }

    public static String getServer() {
        String server = PREFS.get(KEY_SERVER, null);
        if (server == null || server.isBlank()) {
            return DEFAULT_SERVER;
        }
        return server;
    }

    public static void setServer(String server) {
        if (server == null || server.isBlank()) {
            server = DEFAULT_SERVER;
        }
        PREFS.put(KEY_SERVER, server);
        flush();
    }

    private static void flush() {
        try {
            PREFS.flush();
        } catch (Exception e) {
            System.err.println("Could not save EDEX settings: " + e.getMessage());
        }
    }
}
