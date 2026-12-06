package org.telegram.messenger;

import android.content.Context;
import android.util.Log;

import com.google.firebase.FirebaseApp;
import com.google.firebase.FirebaseOptions;

public final class OptionalFirebase {
    private static boolean checked;
    private static FirebaseApp app;

    private OptionalFirebase() {}

    public static synchronized FirebaseApp get(Context context) {
        if (!checked) {
            checked = true;
            try {
                FirebaseOptions options = FirebaseOptions.fromResource(context);
                if (options == null || !options.getApplicationId().matches("1:[0-9]+:android:[0-9a-fA-F]+")
                        || options.getApiKey() == null || !options.getApiKey().matches("AIza[A-Za-z0-9_-]{35}")
                        || options.getProjectId() == null || options.getProjectId().isEmpty()) {
                    return null;
                }
                app = FirebaseApp.initializeApp(context, options);
            } catch (RuntimeException | LinkageError e) {
                Log.w("TgFirebase", "Optional Firebase initialization failed", e);
            }
        }
        return app;
    }
}
