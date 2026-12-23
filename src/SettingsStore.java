import java.util.prefs.Preferences;

public final class SettingsStore {

    private static final Preferences PREFS =
            Preferences.userRoot().node("WeatherDataControl");

    private SettingsStore() {}

    public static void saveString(String key, String value) {
        PREFS.put(key, value);
        flush();
    }

    public static void saveBoolean(String key, boolean value) {
        PREFS.putBoolean(key, value);
        flush();
    }

    public static void saveInt(String key, int value) {
        PREFS.putInt(key, value);
        flush();
    }

    public static void saveDouble(String key, double value) {
        PREFS.putDouble(key, value);
        flush();
    }

    public static String getString(String key, String defaultValue) {
        return PREFS.get(key, defaultValue);
    }

    public static boolean getBoolean(String key, boolean defaultValue) {
        return PREFS.getBoolean(key, defaultValue);
    }

    public static int getInt(String key, int defaultValue) {
        return PREFS.getInt(key, defaultValue);
    }

    public static double getDouble(String key, double defaultValue) {
        return PREFS.getDouble(key, defaultValue);
    }

    public static void remove(String key) {
        PREFS.remove(key);
        flush();
    }

    private static void flush() {
        try {
            PREFS.flush();
        } catch (Exception e) {
            System.err.println("Could not save settings: " + e.getMessage());
        }
    }
}
