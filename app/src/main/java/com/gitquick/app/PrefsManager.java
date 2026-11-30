package com.gitquick.app;

import android.content.Context;
import android.content.SharedPreferences;

import java.util.HashSet;
import java.util.Set;

public class PrefsManager {
    private static final String PREFS_NAME = "gitquick_prefs";
    private static final String KEY_TOKEN = "github_token";
    private static final String KEY_LAST_REPO = "last_repo";
    private static final String KEY_SELF_REPO = "self_repo";
    private static final String KEY_INSTALLED_RUN_ID = "installed_run_id";
    private static final String KEY_THEME_MODE = "theme_mode"; // 1 = светлая (бумага), 2 = тёмная (тактильный)
    private static final String KEY_PINNED_REPOS = "pinned_repos";
    private static final String KEY_NOTIFY_BUILD = "notify_build_done";

    public void saveNotifyBuildDone(boolean enabled) {
        prefs.edit().putBoolean(KEY_NOTIFY_BUILD, enabled).apply();
    }

    public boolean isNotifyBuildDone() {
        return prefs.getBoolean(KEY_NOTIFY_BUILD, false);
    }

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
        prefs.edit().putString(KEY_LAST_REPO, fullName == null ? "" : fullName).apply();
    }

    public String getLastRepo() {
        return prefs.getString(KEY_LAST_REPO, "");
    }

    public void saveSelfRepo(String fullName) {
        prefs.edit().putString(KEY_SELF_REPO, fullName == null ? "" : fullName).apply();
    }

    public String getSelfRepo() {
        return prefs.getString(KEY_SELF_REPO, "");
    }

    public void saveInstalledRunId(long runId) {
        prefs.edit().putLong(KEY_INSTALLED_RUN_ID, runId).apply();
    }

    public long getInstalledRunId() {
        return prefs.getLong(KEY_INSTALLED_RUN_ID, -1L);
    }

    public void saveThemeMode(int mode) {
        prefs.edit().putInt(KEY_THEME_MODE, mode).apply();
    }

    public int getThemeMode() {
        return prefs.getInt(KEY_THEME_MODE, 2); // По умолчанию тёмная (Тактильный)
    }

    public Set<String> getPinnedRepos() {
        return new HashSet<>(prefs.getStringSet(KEY_PINNED_REPOS, new HashSet<>()));
    }

    public boolean isPinned(String repoFullName) {
        return getPinnedRepos().contains(repoFullName);
    }

    public boolean togglePinRepo(String repoFullName) {
        Set<String> pinned = getPinnedRepos();
        boolean nowPinned;
        if (pinned.contains(repoFullName)) {
            pinned.remove(repoFullName);
            nowPinned = false;
        } else {
            pinned.add(repoFullName);
            nowPinned = true;
        }
        prefs.edit().putStringSet(KEY_PINNED_REPOS, pinned).apply();
        return nowPinned;
    }
}
