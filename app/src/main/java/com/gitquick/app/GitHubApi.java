package com.gitquick.app;

import android.net.Uri;
import android.os.Handler;
import android.os.Looper;
import android.util.Base64;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.TimeUnit;

import okhttp3.Call;
import okhttp3.MediaType;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.RequestBody;
import okhttp3.Response;

public class GitHubApi {
    private static final String BASE_URL = "https://api.github.com";
    private static final MediaType JSON_TYPE = MediaType.get("application/json; charset=utf-8");

    private final OkHttpClient client;
    private final String token;
    private final Handler mainHandler = new Handler(Looper.getMainLooper());

    public interface Callback<T> {
        void onSuccess(T result);
        void onError(String error);
    }

    public static class RepoItem {
        public String fullName;
        public String defaultBranch;
        public boolean isPrivate;
    }

    public static class ContentItem {
        public String name;
        public String path;
        public String type; // "dir" или "file"
        public String sha;
        public long size;
    }

    public static class FileData {
        public String name;
        public String path;
        public String sha;
        public String text;
    }

    public static class WorkflowRun {
        public long id;
        public String name;
        public String status;      // queued, in_progress, completed
        public String conclusion;  // success, failure, cancelled, null
        public String commitMsg;
        public String createdAt;
    }

    public static class ArtifactItem {
        public long id;
        public String name;
        public long sizeBytes;
        public String downloadUrl;
    }

    public GitHubApi(String token) {
        this.token = token;
        this.client = new OkHttpClient.Builder()
                .connectTimeout(20, TimeUnit.SECONDS)
                .readTimeout(40, TimeUnit.SECONDS)
                .writeTimeout(40, TimeUnit.SECONDS)
                .build();
    }

    private Request.Builder baseRequest(String url) {
        return new Request.Builder()
                .url(url)
                .header("Authorization", "Bearer " + token)
                .header("Accept", "application/vnd.github+json")
                .header("X-GitHub-Api-Version", "2022-11-28");
    }

    private String encodePath(String path) {
        if (path == null || path.isEmpty()) return "";
        String[] parts = path.split("/");
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < parts.length; i++) {
            if (parts[i].isEmpty()) continue;
            if (sb.length() > 0) sb.append("/");
            sb.append(Uri.encode(parts[i]));
        }
        return sb.toString();
    }

    private <T> void postSuccess(Callback<T> cb, T data) {
        mainHandler.post(() -> cb.onSuccess(data));
    }

    private <T> void postError(Callback<T> cb, String msg) {
        mainHandler.post(() -> cb.onError(msg));
    }

    // 1. Список репозиториев (свежие сверху)
    public void getRepos(Callback<List<RepoItem>> cb) {
        Request req = baseRequest(BASE_URL + "/user/repos?sort=updated&per_page=100").get().build();
        client.newCall(req).enqueue(new okhttp3.Callback() {
            @Override
            public void onFailure(Call call, IOException e) {
                postError(cb, "Ошибка сети: " + e.getMessage());
            }

            @Override
            public void onResponse(Call call, Response response) throws IOException {
                String body = response.body() != null ? response.body().string() : "";
                if (!response.isSuccessful()) {
                    postError(cb, "HTTP " + response.code() + ": проверь токен");
                    return;
                }
                try {
                    JSONArray arr = new JSONArray(body);
                    List<RepoItem> list = new ArrayList<>();
                    for (int i = 0; i < arr.length(); i++) {
                        JSONObject o = arr.getJSONObject(i);
                        RepoItem item = new RepoItem();
                        item.fullName = o.getString("full_name");
                        item.defaultBranch = o.optString("default_branch", "main");
                        item.isPrivate = o.optBoolean("private", false);
                        list.add(item);
                    }
                    postSuccess(cb, list);
                } catch (Exception e) {
                    postError(cb, "Ошибка парсинга: " + e.getMessage());
                }
            }
        });
    }

    // 2. Содержимое папки (папки сверху, затем файлы)
    public void getContents(String repo, String path, Callback<List<ContentItem>> cb) {
        String encoded = encodePath(path);
        String url = BASE_URL + "/repos/" + repo + "/contents" + (encoded.isEmpty() ? "" : "/" + encoded);
        Request req = baseRequest(url).get().build();

        client.newCall(req).enqueue(new okhttp3.Callback() {
            @Override
            public void onFailure(Call call, IOException e) {
                postError(cb, "Ошибка сети: " + e.getMessage());
            }

            @Override
            public void onResponse(Call call, Response response) throws IOException {
                String body = response.body() != null ? response.body().string() : "";
                if (response.code() == 404) {
                    postSuccess(cb, new ArrayList<>()); // Пустой репозиторий
                    return;
                }
                if (!response.isSuccessful()) {
                    postError(cb, "HTTP " + response.code());
                    return;
                }
                try {
                    JSONArray arr = new JSONArray(body);
                    List<ContentItem> list = new ArrayList<>();
                    for (int i = 0; i < arr.length(); i++) {
                        JSONObject o = arr.getJSONObject(i);
                        ContentItem item = new ContentItem();
                        item.name = o.getString("name");
                        item.path = o.getString("path");
                        item.type = o.getString("type");
                        item.sha = o.optString("sha", "");
                        item.size = o.optLong("size", 0);
                        list.add(item);
                    }
                    Collections.sort(list, (a, b) -> {
                        boolean aDir = "dir".equals(a.type);
                        boolean bDir = "dir".equals(b.type);
                        if (aDir != bDir) return aDir ? -1 : 1;
                        return a.name.compareToIgnoreCase(b.name);
                    });
                    postSuccess(cb, list);
                } catch (Exception e) {
                    postError(cb, "Ошибка чтения папки: " + e.getMessage());
                }
            }
        });
    }

    // 3. Чтение текстового файла
    public void getFileContent(String repo, String path, Callback<FileData> cb) {
        String url = BASE_URL + "/repos/" + repo + "/contents/" + encodePath(path);
        Request req = baseRequest(url).get().build();

        client.newCall(req).enqueue(new okhttp3.Callback() {
            @Override
            public void onFailure(Call call, IOException e) {
                postError(cb, "Ошибка сети: " + e.getMessage());
            }

            @Override
            public void onResponse(Call call, Response response) throws IOException {
                String body = response.body() != null ? response.body().string() : "";
                if (!response.isSuccessful()) {
                    postError(cb, "HTTP " + response.code());
                    return;
                }
                try {
                    JSONObject o = new JSONObject(body);
                    FileData data = new FileData();
                    data.name = o.getString("name");
                    data.path = o.getString("path");
                    data.sha = o.getString("sha");
                    String b64 = o.optString("content", "");
                    byte[] decoded = Base64.decode(b64, Base64.DEFAULT);
                    data.text = new String(decoded, StandardCharsets.UTF_8);
                    postSuccess(cb, data);
                } catch (Exception e) {
                    postError(cb, "Не удалось декодировать файл: " + e.getMessage());
                }
            }
        });
    }

    // 4. Загрузка или перезапись файла (если sha == null, сам проверит существование)
    public void uploadFile(String repo, String path, byte[] bytes, String knownSha, String commitMsg, Callback<String> cb) {
        String url = BASE_URL + "/repos/" + repo + "/contents/" + encodePath(path);

        if (knownSha != null && !knownSha.isEmpty()) {
            putFileInternal(url, bytes, knownSha, commitMsg, cb);
            return;
        }

        // Проверяем, существует ли уже файл, чтобы получить его SHA для перезаписи
        Request checkReq = baseRequest(url).get().build();
        client.newCall(checkReq).enqueue(new okhttp3.Callback() {
            @Override
            public void onFailure(Call call, IOException e) {
                postError(cb, "Ошибка сети: " + e.getMessage());
            }

            @Override
            public void onResponse(Call call, Response response) throws IOException {
                String existingSha = null;
                if (response.isSuccessful() && response.body() != null) {
                    try {
                        JSONObject o = new JSONObject(response.body().string());
                        existingSha = o.optString("sha", null);
                    } catch (Exception ignored) {}
                }
                response.close();
                putFileInternal(url, bytes, existingSha, commitMsg, cb);
            }
        });
    }

    private void putFileInternal(String url, byte[] bytes, String sha, String commitMsg, Callback<String> cb) {
        try {
            JSONObject payload = new JSONObject();
            payload.put("message", commitMsg == null || commitMsg.isEmpty() ? "Update via GitQuick" : commitMsg);
            payload.put("content", Base64.encodeToString(bytes, Base64.NO_WRAP));
            if (sha != null && !sha.isEmpty()) {
                payload.put("sha", sha);
            }

            Request req = baseRequest(url)
                    .put(RequestBody.create(payload.toString(), JSON_TYPE))
                    .build();

            client.newCall(req).enqueue(new okhttp3.Callback() {
                @Override
                public void onFailure(Call call, IOException e) {
                    postError(cb, "Ошибка отправки: " + e.getMessage());
                }

                @Override
                public void onResponse(Call call, Response response) throws IOException {
                    String body = response.body() != null ? response.body().string() : "";
                    if (!response.isSuccessful()) {
                        postError(cb, "Ошибка коммита (" + response.code() + "): " + body);
                        return;
                    }
                    try {
                        JSONObject res = new JSONObject(body);
                        String newSha = res.getJSONObject("content").getString("sha");
                        postSuccess(cb, newSha);
                    } catch (Exception e) {
                        postSuccess(cb, "");
                    }
                }
            });
        } catch (Exception e) {
            postError(cb, "Ошибка формирования JSON: " + e.getMessage());
        }
    }

    // 5. Список последних запусков GitHub Actions
    public void getWorkflowRuns(String repo, Callback<List<WorkflowRun>> cb) {
        String url = BASE_URL + "/repos/" + repo + "/actions/runs?per_page=15";
        Request req = baseRequest(url).get().build();

        client.newCall(req).enqueue(new okhttp3.Callback() {
            @Override
            public void onFailure(Call call, IOException e) {
                postError(cb, "Ошибка сети: " + e.getMessage());
            }

            @Override
            public void onResponse(Call call, Response response) throws IOException {
                String body = response.body() != null ? response.body().string() : "";
                if (!response.isSuccessful()) {
                    postError(cb, "HTTP " + response.code());
                    return;
                }
                try {
                    JSONArray arr = new JSONObject(body).getJSONArray("workflow_runs");
                    List<WorkflowRun> list = new ArrayList<>();
                    for (int i = 0; i < arr.length(); i++) {
                        JSONObject o = arr.getJSONObject(i);
                        WorkflowRun r = new WorkflowRun();
                        r.id = o.getLong("id");
                        r.name = o.optString("name", "Workflow");
                        r.status = o.optString("status", "");
                        r.conclusion = o.isNull("conclusion") ? "" : o.optString("conclusion", "");
                        r.createdAt = o.optString("created_at", "");
                        JSONObject hc = o.optJSONObject("head_commit");
                        r.commitMsg = hc != null ? hc.optString("message", "") : "";
                        list.add(r);
                    }
                    postSuccess(cb, list);
                } catch (Exception e) {
                    postError(cb, "Ошибка парсинга Actions: " + e.getMessage());
                }
            }
        });
    }

    // 6. Артефакты (собранные APK) конкретного запуска
    public void getArtifacts(String repo, long runId, Callback<List<ArtifactItem>> cb) {
        String url = BASE_URL + "/repos/" + repo + "/actions/runs/" + runId + "/artifacts";
        Request req = baseRequest(url).get().build();

        client.newCall(req).enqueue(new okhttp3.Callback() {
            @Override
            public void onFailure(Call call, IOException e) {
                postError(cb, "Ошибка сети: " + e.getMessage());
            }

            @Override
            public void onResponse(Call call, Response response) throws IOException {
                String body = response.body() != null ? response.body().string() : "";
                if (!response.isSuccessful()) {
                    postError(cb, "HTTP " + response.code());
                    return;
                }
                try {
                    JSONArray arr = new JSONObject(body).getJSONArray("artifacts");
                    List<ArtifactItem> list = new ArrayList<>();
                    for (int i = 0; i < arr.length(); i++) {
                        JSONObject o = arr.getJSONObject(i);
                        ArtifactItem a = new ArtifactItem();
                        a.id = o.getLong("id");
                        a.name = o.getString("name");
                        a.sizeBytes = o.optLong("size_in_bytes", 0);
                        a.downloadUrl = o.getString("archive_download_url");
                        list.add(a);
                    }
                    postSuccess(cb, list);
                } catch (Exception e) {
                    postError(cb, "Ошибка парсинга артефактов: " + e.getMessage());
                }
            }
        });
    }

    // 7. Скачивание ZIP-артефакта на телефон
    public void downloadArtifact(String downloadUrl, File destFile, Callback<File> cb) {
        Request req = baseRequest(downloadUrl).get().build();
        client.newCall(req).enqueue(new okhttp3.Callback() {
            @Override
            public void onFailure(Call call, IOException e) {
                postError(cb, "Ошибка скачивания: " + e.getMessage());
            }

            @Override
            public void onResponse(Call call, Response response) throws IOException {
                if (!response.isSuccessful() || response.body() == null) {
                    postError(cb, "Не удалось скачать (HTTP " + response.code() + ")");
                    return;
                }
                try (InputStream in = response.body().byteStream();
                     FileOutputStream out = new FileOutputStream(destFile)) {
                    byte[] buf = new byte[8192];
                    int len;
                    while ((len = in.read(buf)) != -1) {
                        out.write(buf, 0, len);
                    }
                    postSuccess(cb, destFile);
                } catch (Exception e) {
                    postError(cb, "Ошибка сохранения файла: " + e.getMessage());
                }
            }
        });
    }
}
