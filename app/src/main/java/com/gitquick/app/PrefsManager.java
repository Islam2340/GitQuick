package com.gitquick.app;

import android.content.Context;
import android.content.SharedPreferences;

public class PrefsManager {
    private static final String PREFS_NAME = "gitquick_prefs";
    private static final String KEY_TOKEN = "github_token";
    private static final String KEY_LAST_REPO = "last_repo";

    private final SharedPreferences prefs;

    public PrefsManager(Context context) {
        prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
    }

    public void saveToken(String token) {
        prefs.edit().putString(KEY_TOKEN, token.trim()).apply();
    }

    public String getToken() {
        return prefs.getString(KEY_TOKEN, "");
    }

    public boolean hasToken() {
        return !getToken().isEmpty();
    }

    public void saveLastRepo(String fullName) {
        prefs.edit().putString(KEY_LAST_REPO, fullName).apply();
    }

    public String getLastRepo() {
        return prefs.getString(KEY_LAST_REPO, "");
    }
}
