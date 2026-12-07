import com.mywhoosh2garmin.win.garmin.LoginHookScript;

import java.nio.file.Files;
import java.nio.file.Path;

/** Scrive i due script di cattura (CEF e JavaFX) per il test in Node. */
public class PrintHook {
    public static void main(String[] args) throws Exception {
        Path dir = Files.createDirectories(Path.of(args[0]));
        Files.writeString(dir.resolve("hook-cef.js"), LoginHookScript.forCef());
        Files.writeString(dir.resolve("hook-javafx.js"), LoginHookScript.forJavaFx());
        System.out.println(LoginHookScript.CEF_PREFIX);
    }
}
