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
        public String type;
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
        public long workflowId;
        public String name;
        public String headBranch;
        public String status;
        public String conclusion;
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
                .readTimeout(60, TimeUnit.SECONDS)
                .writeTimeout(60, TimeUnit.SECONDS)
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
        for (String part : parts) {
            if (part.isEmpty()) continue;
            if (sb.length() > 0) sb.append("/");
            sb.append(Uri.encode(part));
        }
        return sb.toString();
    }

    private <T> void postSuccess(Callback<T> cb, T data) {
        mainHandler.post(() -> cb.onSuccess(data));
    }

    private <T> void postError(Callback<T> cb, String msg) {
        mainHandler.post(() -> cb.onError(msg));
    }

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
                    postSuccess(cb, new ArrayList<>());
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

    public void getRepoFolders(String repo, Callback<List<String>> cb) {
        String url = BASE_URL + "/repos/" + repo + "/git/trees/HEAD?recursive=1";
        Request req = baseRequest(url).get().build();

        client.newCall(req).enqueue(new okhttp3.Callback() {
            @Override
            public void onFailure(Call call, IOException e) {
                postError(cb, "Ошибка загрузки дерева: " + e.getMessage());
            }

            @Override
            public void onResponse(Call call, Response response) throws IOException {
                String body = response.body() != null ? response.body().string() : "";
                if (!response.isSuccessful()) {
                    postSuccess(cb, new ArrayList<>());
                    return;
                }
                try {
                    JSONArray tree = new JSONObject(body).optJSONArray("tree");
                    List<String> folders = new ArrayList<>();
                    if (tree != null) {
                        for (int i = 0; i < tree.length(); i++) {
                            JSONObject node = tree.getJSONObject(i);
                            if ("tree".equals(node.optString("type"))) {
                                folders.add(node.getString("path"));
                            }
                        }
                    }
                    Collections.sort(folders, String::compareToIgnoreCase);
                    postSuccess(cb, folders);
                } catch (Exception e) {
                    postError(cb, "Ошибка дерева: " + e.getMessage());
                }
            }
        });
    }

    public void getFolderFiles(String repo, String folderPath, Callback<List<ContentItem>> cb) {
        String url = BASE_URL + "/repos/" + repo + "/git/trees/HEAD?recursive=1";
        Request req = baseRequest(url).get().build();
        String prefix = folderPath.endsWith("/") ? folderPath : folderPath + "/";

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
                    JSONArray tree = new JSONObject(body).optJSONArray("tree");
                    List<ContentItem> files = new ArrayList<>();
                    if (tree != null) {
                        for (int i = 0; i < tree.length(); i++) {
                            JSONObject node = tree.getJSONObject(i);
                            if ("blob".equals(node.optString("type"))) {
                                String p = node.getString("path");
                                if (p.startsWith(prefix)) {
                                    ContentItem item = new ContentItem();
                                    item.path = p;
                                    item.sha = node.optString("sha", "");
                                    item.type = "file";
                                    files.add(item);
                                }
                            }
                        }
                    }
                    postSuccess(cb, files);
                } catch (Exception e) {
                    postError(cb, "Ошибка чтения папки: " + e.getMessage());
                }
            }
        });
    }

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

    public void uploadFile(String repo, String path, byte[] bytes, String knownSha, String commitMsg, Callback<String> cb) {
        String url = BASE_URL + "/repos/" + repo + "/contents/" + encodePath(path);

        if (knownSha != null && !knownSha.isEmpty()) {
            putFileInternal(url, bytes, knownSha, commitMsg, cb);
            return;
        }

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

    public void deleteFile(String repo, String path, String knownSha, String commitMsg, Callback<Void> cb) {
        String url = BASE_URL + "/repos/" + repo + "/contents/" + encodePath(path);
        if (knownSha != null && !knownSha.isEmpty()) {
            deleteFileInternal(url, knownSha, commitMsg, cb);
            return;
        }
        Request checkReq = baseRequest(url).get().build();
        client.newCall(checkReq).enqueue(new okhttp3.Callback() {
            @Override
            public void onFailure(Call call, IOException e) {
                postError(cb, "Ошибка сети: " + e.getMessage());
            }

            @Override
            public void onResponse(Call call, Response response) throws IOException {
                String body = response.body() != null ? response.body().string() : "";
                if (!response.isSuccessful()) {
                    postError(cb, "Файл не найден (HTTP " + response.code() + ")");
                    return;
                }
                try {
                    String sha = new JSONObject(body).getString("sha");
                    deleteFileInternal(url, sha, commitMsg, cb);
                } catch (Exception e) {
                    postError(cb, "Не удалось получить SHA: " + e.getMessage());
                }
            }
        });
    }

    private void deleteFileInternal(String url, String sha, String commitMsg, Callback<Void> cb) {
        try {
            JSONObject payload = new JSONObject();
            payload.put("message", commitMsg == null || commitMsg.isEmpty() ? "Delete via GitQuick" : commitMsg);
            payload.put("sha", sha);

            Request req = baseRequest(url)
                    .delete(RequestBody.create(payload.toString(), JSON_TYPE))
                    .build();

            client.newCall(req).enqueue(new okhttp3.Callback() {
                @Override
                public void onFailure(Call call, IOException e) {
                    postError(cb, "Ошибка удаления: " + e.getMessage());
                }

                @Override
                public void onResponse(Call call, Response response) throws IOException {
                    String body = response.body() != null ? response.body().string() : "";
                    if (!response.isSuccessful()) {
                        postError(cb, "Ошибка удаления (" + response.code() + "): " + body);
                        return;
                    }
                    postSuccess(cb, null);
                }
            });
        } catch (Exception e) {
            postError(cb, "Ошибка JSON: " + e.getMessage());
        }
    }

    public void renameFile(String repo, String oldPath, String newPath, Callback<Void> cb) {
        String oldUrl = BASE_URL + "/repos/" + repo + "/contents/" + encodePath(oldPath);
        Request req = baseRequest(oldUrl).get().build();
        client.newCall(req).enqueue(new okhttp3.Callback() {
            @Override
            public void onFailure(Call call, IOException e) {
                postError(cb, "Ошибка сети: " + e.getMessage());
            }

            @Override
            public void onResponse(Call call, Response response) throws IOException {
                String body = response.body() != null ? response.body().string() : "";
                if (!response.isSuccessful()) {
                    postError(cb, "Не удалось прочитать файл (HTTP " + response.code() + ")");
                    return;
                }
                try {
                    JSONObject o = new JSONObject(body);
                    String oldSha = o.getString("sha");
                    String b64 = o.optString("content", "");
                    byte[] rawBytes = Base64.decode(b64, Base64.DEFAULT);

                    uploadFile(repo, newPath, rawBytes, null, "Rename " + oldPath + " -> " + newPath, new Callback<String>() {
                        @Override
                        public void onSuccess(String result) {
                            deleteFile(repo, oldPath, oldSha, "Remove old " + oldPath, cb);
                        }

                        @Override
                        public void onError(String error) {
                            postError(cb, error);
                        }
                    });
                } catch (Exception e) {
                    postError(cb, "Ошибка переименования: " + e.getMessage());
                }
            }
        });
    }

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
                        r.workflowId = o.optLong("workflow_id", 0L);
                        r.name = o.optString("name", "Workflow");
                        r.headBranch = o.optString("head_branch", "main");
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

    public void triggerWorkflowDispatch(String repo, long workflowId, String refBranch, Callback<Void> cb) {
        String url = BASE_URL + "/repos/" + repo + "/actions/workflows/" + workflowId + "/dispatches";
        try {
            JSONObject payload = new JSONObject();
            payload.put("ref", (refBranch == null || refBranch.isEmpty()) ? "main" : refBranch);

            Request req = baseRequest(url)
                    .post(RequestBody.create(payload.toString(), JSON_TYPE))
                    .build();

            client.newCall(req).enqueue(new okhttp3.Callback() {
                @Override
                public void onFailure(Call call, IOException e) {
                    postError(cb, "Ошибка запуска сборки: " + e.getMessage());
                }

                @Override
                public void onResponse(Call call, Response response) throws IOException {
                    String body = response.body() != null ? response.body().string() : "";
                    if (!response.isSuccessful()) {
                        postError(cb, "Не удалось запустить (" + response.code() + "): " + body);
                        return;
                    }
                    postSuccess(cb, null);
                }
            });
        } catch (Exception e) {
            postError(cb, "Ошибка запроса: " + e.getMessage());
        }
    }
    public interface PreviousCommitCallback {
        void onFound(String parentSha, String parentMessage);
        void onError(String error);
    }

    public void getPreviousCommit(String repo, String branch, PreviousCommitCallback cb) {
        String safeBranch = (branch == null || branch.isEmpty()) ? "main" : branch;
        String url = BASE_URL + "/repos/" + repo + "/commits?sha=" + Uri.encode(safeBranch) + "&per_page=2";
        Request req = baseRequest(url).get().build();

        client.newCall(req).enqueue(new okhttp3.Callback() {
            @Override
            public void onFailure(Call call, IOException e) {
                postError(new Callback<Void>() {
                    @Override public void onSuccess(Void r) {}
                    @Override public void onError(String err) { cb.onError(err); }
                }, "Ошибка сети: " + e.getMessage());
            }

            @Override
            public void onResponse(Call call, Response response) throws IOException {
                String body = response.body() != null ? response.body().string() : "";
                if (!response.isSuccessful()) {
                    mainHandler.post(() -> cb.onError("Не удалось получить коммиты (HTTP " + response.code() + ")"));
                    return;
                }
                try {
                    JSONArray arr = new JSONArray(body);
                    if (arr.length() < 2) {
                        mainHandler.post(() -> cb.onError("Нет предыдущего коммита для отката"));
                        return;
                    }
                    JSONObject prev = arr.getJSONObject(1);
                    String sha = prev.getString("sha");
                    JSONObject commitObj = prev.optJSONObject("commit");
                    String msg = commitObj != null ? commitObj.optString("message", "") : "";
                    String firstLine = msg.split("\n")[0];
                    mainHandler.post(() -> cb.onFound(sha, firstLine));
                } catch (Exception e) {
                    mainHandler.post(() -> cb.onError("Ошибка разбора коммитов: " + e.getMessage()));
                }
            }
        });
    }

    public void resetBranchToCommit(String repo, String branch, String targetSha, Callback<Void> cb) {
        String safeBranch = (branch == null || branch.isEmpty()) ? "main" : branch;
        String url = BASE_URL + "/repos/" + repo + "/git/refs/heads/" + encodePath(safeBranch);
        try {
            JSONObject payload = new JSONObject();
            payload.put("sha", targetSha);
            payload.put("force", true);

            Request req = baseRequest(url)
                    .patch(RequestBody.create(payload.toString(), JSON_TYPE))
                    .build();

            client.newCall(req).enqueue(new okhttp3.Callback() {
                @Override
                public void onFailure(Call call, IOException e) {
                    postError(cb, "Ошибка отката ветки: " + e.getMessage());
                }

                @Override
                public void onResponse(Call call, Response response) throws IOException {
                    String body = response.body() != null ? response.body().string() : "";
                    if (!response.isSuccessful()) {
                        postError(cb, "Не удалось откатить (" + response.code() + "): " + body);
                        return;
                    }
                    postSuccess(cb, null);
                }
            });
        } catch (Exception e) {
            postError(cb, "Ошибка запроса отката: " + e.getMessage());
        }
    }

    public void cancelWorkflowRun(String repo, long runId, Callback<Void> cb) {
        String url = BASE_URL + "/repos/" + repo + "/actions/runs/" + runId + "/cancel";
        Request req = baseRequest(url)
                .post(RequestBody.create("", JSON_TYPE))
                .build();

        client.newCall(req).enqueue(new okhttp3.Callback() {
            @Override
            public void onFailure(Call call, IOException e) {
                postError(cb, "Ошибка отмены сборки: " + e.getMessage());
            }

            @Override
            public void onResponse(Call call, Response response) throws IOException {
                String body = response.body() != null ? response.body().string() : "";
                if (!response.isSuccessful() && response.code() != 202) {
                    postError(cb, "Не удалось отменить (" + response.code() + "): " + body);
                    return;
                }
                postSuccess(cb, null);
            }
        });
    }

    public void getFailedJobLog(String repo, long runId, Callback<String> cb) {
        String jobsUrl = BASE_URL + "/repos/" + repo + "/actions/runs/" + runId + "/jobs";
        Request req = baseRequest(jobsUrl).get().build();

        client.newCall(req).enqueue(new okhttp3.Callback() {
            @Override
            public void onFailure(Call call, IOException e) {
                postError(cb, "Ошибка сети: " + e.getMessage());
            }

            @Override
            public void onResponse(Call call, Response response) throws IOException {
                String body = response.body() != null ? response.body().string() : "";
                if (!response.isSuccessful()) {
                    postError(cb, "Не удалось получить задачи (HTTP " + response.code() + ")");
                    return;
                }
                try {
                    JSONArray jobs = new JSONObject(body).getJSONArray("jobs");
                    long targetJobId = -1;
                    String failedStepInfo = "";

                    for (int i = 0; i < jobs.length(); i++) {
                        JSONObject job = jobs.getJSONObject(i);
                        if ("failure".equals(job.optString("conclusion"))) {
                            targetJobId = job.getLong("id");
                            JSONArray steps = job.optJSONArray("steps");
                            if (steps != null) {
                                for (int s = 0; s < steps.length(); s++) {
                                    JSONObject st = steps.getJSONObject(s);
                                    if ("failure".equals(st.optString("conclusion"))) {
                                        failedStepInfo = "Упавший шаг: " + st.optString("name") + "\n\n";
                                        break;
                                    }
                                }
                            }
                            break;
                        }
                    }

                    if (targetJobId == -1 && jobs.length() > 0) {
                        targetJobId = jobs.getJSONObject(0).getLong("id");
                    }
                    if (targetJobId == -1) {
                        postError(cb, "Задачи сборки не найдены");
                        return;
                    }

                    final String header = failedStepInfo;
                    String logUrl = BASE_URL + "/repos/" + repo + "/actions/jobs/" + targetJobId + "/logs";
                    Request logReq = baseRequest(logUrl).get().build();
                    client.newCall(logReq).enqueue(new okhttp3.Callback() {
                        @Override
                        public void onFailure(Call call, IOException e) {
                            postError(cb, "Ошибка загрузки лога: " + e.getMessage());
                        }

                        @Override
                        public void onResponse(Call call, Response logResp) throws IOException {
                            String fullLog = logResp.body() != null ? logResp.body().string() : "";
                            if (!logResp.isSuccessful() || fullLog.isEmpty()) {
                                postError(cb, "Лог недоступен (HTTP " + logResp.code() + ")");
                                return;
                            }
                            String trimmed = fullLog.length() > 12000
                                    ? "... (показан конец лога) ...\n\n" + fullLog.substring(fullLog.length() - 12000)
                                    : fullLog;
                            postSuccess(cb, header + trimmed);
                        }
                    });
                } catch (Exception e) {
                    postError(cb, "Ошибка разбора лога: " + e.getMessage());
                }
            }
        });
    }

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

    public void downloadRepoZip(String repo, File destFile, Callback<File> cb) {
        String url = BASE_URL + "/repos/" + repo + "/zipball";
        Request req = baseRequest(url).get().build();
        client.newCall(req).enqueue(new okhttp3.Callback() {
            @Override
            public void onFailure(Call call, IOException e) {
                postError(cb, "Ошибка скачивания ZIP: " + e.getMessage());
            }

            @Override
            public void onResponse(Call call, Response response) throws IOException {
                if (!response.isSuccessful() || response.body() == null) {
                    postError(cb, "Не удалось скачать ZIP (HTTP " + response.code() + ")");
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
                    postError(cb, "Ошибка сохранения ZIP: " + e.getMessage());
                }
            }
        });
    }
}
