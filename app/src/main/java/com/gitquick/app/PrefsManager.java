package com.gitquick.app;

import android.content.Context;
import android.content.SharedPreferences;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

public class PrefsManager {

    private static final String PREFS_NAME = "gitquick_prefs";
    private static final String KEY_TOKEN = "github_token";
    private static final String KEY_ACCOUNTS = "github_accounts_json";
    private static final String KEY_ACTIVE_ACCOUNT_ID = "active_account_id";
    private static final String KEY_LAST_REPO = "last_repo";
    private static final String KEY_SELF_REPO = "self_repo";
    private static final String KEY_INSTALLED_RUN_ID = "installed_run_id";
    private static final String KEY_PINNED_REPOS = "pinned_repos";
    private static final String KEY_THEME_MODE = "theme_mode";
    private static final String KEY_NOTIFY_BUILD_DONE = "notify_build_done";
    private static final String KEY_LAST_NOTIFIED_RUN_ID = "last_notified_run_id";

    public static class Account {
        public final String id;
        public final String label;
        public final String token;

        public Account(String id, String label, String token) {
            this.id = id;
            this.label = label;
            this.token = token;
        }
    }

    private final SharedPreferences prefs;

    public PrefsManager(Context context) {
        this.prefs = context.getApplicationContext().getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
        migrateLegacyTokenIfNeeded();
    }

    private void migrateLegacyTokenIfNeeded() {
        List<Account> list = getAccountsInternal();
        if (!list.isEmpty()) return;
        String legacy = prefs.getString(KEY_TOKEN, "").trim();
        if (!legacy.isEmpty()) {
            addOrSwitchAccount("Основной", legacy);
        }
    }

    public List<Account> getAccounts() {
        return getAccountsInternal();
    }

    private List<Account> getAccountsInternal() {
        List<Account> result = new ArrayList<>();
        String raw = prefs.getString(KEY_ACCOUNTS, "[]");
        try {
            JSONArray arr = new JSONArray(raw);
            for (int i = 0; i < arr.length(); i++) {
                JSONObject o = arr.getJSONObject(i);
                String id = o.optString("id", "");
                String label = o.optString("label", "Аккаунт");
                String token = o.optString("token", "");
                if (!token.isEmpty()) {
                    if (id.isEmpty()) id = String.valueOf(token.hashCode());
                    result.add(new Account(id, label, token));
                }
            }
        } catch (Exception ignored) {}
        return result;
    }

    public String getActiveAccountId() {
        String activeId = prefs.getString(KEY_ACTIVE_ACCOUNT_ID, "");
        List<Account> list = getAccountsInternal();
        if (list.isEmpty()) return "";
        for (Account a : list) {
            if (a.id.equals(activeId)) return a.id;
        }
        return list.get(0).id;
    }

    public Account getActiveAccount() {
        String activeId = getActiveAccountId();
        for (Account a : getAccountsInternal()) {
            if (a.id.equals(activeId)) return a;
        }
        return null;
    }

    public Account addOrSwitchAccount(String label, String token) {
        String cleanToken = token == null ? "" : token.trim();
        if (cleanToken.isEmpty()) return null;
        String cleanLabel = (label == null || label.trim().isEmpty()) ? "GitHub" : label.trim();

        List<Account> list = getAccountsInternal();
        Account target = null;
        for (Account a : list) {
            if (a.token.equals(cleanToken)) {
                target = new Account(a.id, cleanLabel, cleanToken);
                break;
            }
        }
        if (target == null) {
            String id = "acc_" + System.currentTimeMillis() + "_" + Math.abs(cleanToken.hashCode());
            target = new Account(id, cleanLabel, cleanToken);
            list.add(target);
        } else {
            List<Account> updated = new ArrayList<>();
            for (Account a : list) {
                updated.add(a.token.equals(cleanToken) ? target : a);
            }
            list = updated;
        }

        saveAccountsInternal(list, target.id);
        prefs.edit().putString(KEY_TOKEN, cleanToken).apply();
        return target;
    }

    public void switchAccount(String accountId) {
        if (accountId == null || accountId.isEmpty()) return;
        for (Account a : getAccountsInternal()) {
            if (a.id.equals(accountId)) {
                prefs.edit()
                        .putString(KEY_ACTIVE_ACCOUNT_ID, a.id)
                        .putString(KEY_TOKEN, a.token)
                        .apply();
                return;
            }
        }
    }

    public void removeAccount(String accountId) {
        List<Account> list = getAccountsInternal();
        List<Account> remaining = new ArrayList<>();
        for (Account a : list) {
            if (!a.id.equals(accountId)) {
                remaining.add(a);
            }
        }
        String nextActive = remaining.isEmpty() ? "" : remaining.get(0).id;
        String nextToken = remaining.isEmpty() ? "" : remaining.get(0).token;
        saveAccountsInternal(remaining, nextActive);
        prefs.edit().putString(KEY_TOKEN, nextToken).apply();
    }

    private void saveAccountsInternal(List<Account> list, String activeId) {
        JSONArray arr = new JSONArray();
        for (Account a : list) {
            try {
                JSONObject o = new JSONObject();
                o.put("id", a.id);
                o.put("label", a.label);
                o.put("token", a.token);
                arr.put(o);
            } catch (Exception ignored) {}
        }
        prefs.edit()
                .putString(KEY_ACCOUNTS, arr.toString())
                .putString(KEY_ACTIVE_ACCOUNT_ID, activeId == null ? "" : activeId)
                .apply();
    }

    public boolean hasToken() {
        return !getToken().isEmpty();
    }

    public String getToken() {
        Account active = getActiveAccount();
        if (active != null && !active.token.isEmpty()) {
            return active.token;
        }
        return prefs.getString(KEY_TOKEN, "").trim();
    }

    public void saveToken(String token) {
        addOrSwitchAccount("Аккаунт", token);
    }

    private String scopedKey(String baseKey) {
        String id = getActiveAccountId();
        return id.isEmpty() ? baseKey : (baseKey + "_" + id);
    }

    public String getLastRepo() {
        return prefs.getString(scopedKey(KEY_LAST_REPO), "");
    }

    public void saveLastRepo(String repo) {
        prefs.edit().putString(scopedKey(KEY_LAST_REPO), repo == null ? "" : repo).apply();
    }

    public String getSelfRepo() {
        return prefs.getString(KEY_SELF_REPO, "");
    }

    public void saveSelfRepo(String repo) {
        prefs.edit().putString(KEY_SELF_REPO, repo == null ? "" : repo).apply();
    }

    public long getInstalledRunId() {
        return prefs.getLong(KEY_INSTALLED_RUN_ID, -1L);
    }

    public void saveInstalledRunId(long runId) {
        prefs.edit().putLong(KEY_INSTALLED_RUN_ID, runId).apply();
    }

    public Set<String> getPinnedRepos() {
        Set<String> raw = prefs.getStringSet(scopedKey(KEY_PINNED_REPOS), null);
        return raw == null ? new HashSet<>() : new LinkedHashSet<>(raw);
    }

    public boolean togglePinRepo(String repoFullName) {
        Set<String> set = getPinnedRepos();
        boolean pinned;
        if (set.contains(repoFullName)) {
            set.remove(repoFullName);
            pinned = false;
        } else {
            set.add(repoFullName);
            pinned = true;
        }
        prefs.edit().putStringSet(scopedKey(KEY_PINNED_REPOS), set).apply();
        return pinned;
    }

    public int getThemeMode() {
        return prefs.getInt(KEY_THEME_MODE, 2);
    }

    public void saveThemeMode(int mode) {
        prefs.edit().putInt(KEY_THEME_MODE, mode).apply();
    }

    public boolean isNotifyBuildDone() {
        return prefs.getBoolean(KEY_NOTIFY_BUILD_DONE, false);
    }

    public void saveNotifyBuildDone(boolean enabled) {
        prefs.edit().putBoolean(KEY_NOTIFY_BUILD_DONE, enabled).apply();
    }

    public long getLastNotifiedRunId() {
        return prefs.getLong(KEY_LAST_NOTIFIED_RUN_ID, -1L);
    }

    public void saveLastNotifiedRunId(long runId) {
        prefs.edit().putLong(KEY_LAST_NOTIFIED_RUN_ID, runId).apply();
    }
}