package hu.mrflow.labelanalyzer.config;

import java.io.IOException;
import java.io.InputStream;
import java.util.Properties;

/**
 * A build során a Maven `${project.version}`-ből generált verziószám
 * (lásd version.properties, pom.xml resource filtering).
 */
public final class AppVersion {

    private static final String CURRENT = load();

    private AppVersion() {}

    public static String current() {
        return CURRENT;
    }

    private static String load() {
        try (InputStream in = AppVersion.class.getResourceAsStream(
                "/hu/mrflow/labelanalyzer/version.properties")) {
            if (in == null) return "0.0.0";
            Properties props = new Properties();
            props.load(in);
            String v = props.getProperty("version", "0.0.0");
            // Fejlesztői build esetén a filter nem fut le, ilyenkor a nyers "${project.version}" marad
            return v.startsWith("${") ? "0.0.0" : v;
        } catch (IOException e) {
            return "0.0.0";
        }
    }
}
