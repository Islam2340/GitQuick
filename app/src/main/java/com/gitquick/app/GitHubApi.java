package com.gitquick.app;

import android.os.Handler;
import android.os.Looper;
import android.util.Base64;
import android.util.Base64OutputStream;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.io.BufferedOutputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.TimeUnit;

import okhttp3.MediaType;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.RequestBody;
import okhttp3.Response;

public class GitHubApi {

    private static final String BASE_URL = "https://api.github.com";
    private static final MediaType JSON_TYPE = MediaType.parse("application/json; charset=utf-8");

    private final String token;
    private final OkHttpClient client;
    private final Handler mainHandler = new Handler(Looper.getMainLooper());

    public interface Callback<T> {
        void onSuccess(T result);
        void onError(String error);
    }

    public interface PreviousCommitCallback {
        void onFound(String parentSha, String parentMessage);
        void onError(String error);
    }

    public static class RepoItem {
        public final String fullName;
        public final String defaultBranch;
        public final boolean isPrivate;
        public final String updatedAt;

        public RepoItem(String fullName, String defaultBranch, boolean isPrivate, String updatedAt) {
            this.fullName = fullName;
            this.defaultBranch = defaultBranch;
            this.isPrivate = isPrivate;
            this.updatedAt = updatedAt;
        }
    }

    public static class ContentItem {
        public final String name;
        public final String path;
        public final String type;
        public final String sha;
        public final long size;

        public ContentItem(String name, String path, String type, String sha, long size) {
            this.name = name;
            this.path = path;
            this.type = type;
            this.sha = sha;
            this.size = size;
        }
    }

    public static class FileData {
        public final String text;
        public final String sha;

        public FileData(String text, String sha) {
            this.text = text;
            this.sha = sha;
        }
    }

    public static class WorkflowRun {
        public final long id;
        public final long workflowId;
        public final String name;
        public final String status;
        public final String conclusion;
        public final String commitMsg;
        public final String headBranch;
        public final String createdAt;

        public WorkflowRun(long id, long workflowId, String name, String status, String conclusion,
                           String commitMsg, String headBranch, String createdAt) {
            this.id = id;
            this.workflowId = workflowId;
            this.name = name;
            this.status = status;
            this.conclusion = conclusion;
            this.commitMsg = commitMsg;
            this.headBranch = headBranch;
            this.createdAt = createdAt;
        }
    }

    public static class WorkflowItem {
        public final long id;
        public final String name;
        public final String path;
        public final String state;

        public WorkflowItem(long id, String name, String path, String state) {
            this.id = id;
            this.name = name;
            this.path = path;
            this.state = state;
        }
    }

    public static class BranchItem {
        public final String name;
        public final boolean isProtected;

        public BranchItem(String name, boolean isProtected) {
            this.name = name;
            this.isProtected = isProtected;
        }
    }

    public static class PagesInfo {
        public final boolean enabled;
        public final String htmlUrl;
        public final String branch;
        public final String path;

        public PagesInfo(boolean enabled, String htmlUrl, String branch, String path) {
            this.enabled = enabled;
            this.htmlUrl = htmlUrl;
            this.branch = branch;
            this.path = path;
        }
    }

    public static class RepoArtifactItem {
        public final long id;
        public final String name;
        public final long sizeInBytes;
        public final String createdAt;
        public final boolean expired;
        public final long workflowRunId;

        public RepoArtifactItem(long id, String name, long sizeInBytes, String createdAt, boolean expired, long workflowRunId) {
            this.id = id;
            this.name = name;
            this.sizeInBytes = sizeInBytes;
            this.createdAt = createdAt;
            this.expired = expired;
            this.workflowRunId = workflowRunId;
        }
    }

    public static class ActionsCacheItem {
        public final long id;
        public final String key;
        public final long sizeInBytes;
        public final String createdAt;
        public final String lastAccessedAt;

        public ActionsCacheItem(long id, String key, long sizeInBytes, String createdAt, String lastAccessedAt) {
            this.id = id;
            this.key = key;
            this.sizeInBytes = sizeInBytes;
            this.createdAt = createdAt;
            this.lastAccessedAt = lastAccessedAt;
        }
    }

    public static class ReleaseAssetItem {
        public final long id;
        public final String name;
        public final long sizeInBytes;
        public final String apiUrl;
        public final String releaseTag;

        public ReleaseAssetItem(long id, String name, long sizeInBytes, String apiUrl, String releaseTag) {
            this.id = id;
            this.name = name;
            this.sizeInBytes = sizeInBytes;
            this.apiUrl = apiUrl;
            this.releaseTag = releaseTag;
        }
    }

    public static class ArtifactItem {
        public final long id;
        public final String name;
        public final long sizeInBytes;
        public final String downloadUrl;

        public ArtifactItem(long id, String name, long sizeInBytes, String downloadUrl) {
            this.id = id;
            this.name = name;
            this.sizeInBytes = sizeInBytes;
            this.downloadUrl = downloadUrl;
        }
    }

    public GitHubApi(String token) {
        this.token = token;
        this.client = new OkHttpClient.Builder()
                .connectTimeout(25, TimeUnit.SECONDS)
                .readTimeout(120, TimeUnit.SECONDS)
                .writeTimeout(180, TimeUnit.SECONDS)
                .followRedirects(true)
                .build();
    }

    private Request.Builder authRequest(String url) {
        return new Request.Builder()
                .url(url)
                .header("Authorization", "Bearer " + token)
                .header("Accept", "application/vnd.github+json")
                .header("X-GitHub-Api-Version", "2022-11-28");
    }

    private <T> void postSuccess(Callback<T> cb, T data) {
        if (cb != null) mainHandler.post(() -> cb.onSuccess(data));
    }

    private <T> void postError(Callback<T> cb, String err) {
        if (cb != null) mainHandler.post(() -> cb.onError(err));
    }

    private void postCommit(PreviousCommitCallback cb, String sha, String msg) {
        if (cb != null) {
            mainHandler.post(() -> cb.onFound(sha, msg));
        }
    }

    private void postCommitError(PreviousCommitCallback cb, String err) {
        if (cb != null) mainHandler.post(() -> cb.onError(err));
    }

    private String encodePath(String path) {
        if (path == null || path.isEmpty()) return "";
        String[] parts = path.split("/");
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < parts.length; i++) {
            if (i > 0) sb.append("/");
            sb.append(android.net.Uri.encode(parts[i]));
        }
        return sb.toString();
    }

    public void getAuthenticatedUserLogin(Callback<String> cb) {
        new Thread(() -> {
            try {
                Request req = authRequest(BASE_URL + "/user").build();
                try (Response resp = client.newCall(req).execute()) {
                    String body = resp.body() != null ? resp.body().string() : "";
                    if (!resp.isSuccessful()) {
                        postError(cb, "Ошибка проверки токена (" + resp.code() + ")");
                        return;
                    }
                    JSONObject obj = new JSONObject(body);
                    String login = obj.optString("login", "");
                    String name = obj.optString("name", "");
                    String display = !login.isEmpty() ? login : name;
                    postSuccess(cb, display);
                }
            } catch (Exception e) {
                postError(cb, "Ошибка сети: " + e.getMessage());
            }
        }).start();
    }

    public void getRepos(Callback<List<RepoItem>> cb) {
        new Thread(() -> {
            try {
                Request req = authRequest(BASE_URL + "/user/repos?per_page=100&sort=updated&affiliation=owner,collaborator,organization_member").build();
                try (Response resp = client.newCall(req).execute()) {
                    String body = resp.body() != null ? resp.body().string() : "";
                    if (!resp.isSuccessful()) {
                        postError(cb, "Ошибка загрузки репозиториев (" + resp.code() + ")");
                        return;
                    }
                    JSONArray arr = new JSONArray(body);
                    List<RepoItem> list = new ArrayList<>();
                    for (int i = 0; i < arr.length(); i++) {
                        JSONObject o = arr.getJSONObject(i);
                        list.add(new RepoItem(
                                o.getString("full_name"),
                                o.optString("default_branch", "main"),
                                o.optBoolean("private", false),
                                o.optString("pushed_at", o.optString("updated_at", ""))
                        ));
                    }
                    postSuccess(cb, list);
                }
            } catch (Exception e) {
                postError(cb, "Ошибка сети: " + e.getMessage());
            }
        }).start();
    }

    public void createRepo(String name, String description, boolean isPrivate, Callback<RepoItem> cb) {
        new Thread(() -> {
            try {
                JSONObject json = new JSONObject();
                json.put("name", name);
                json.put("description", description == null ? "" : description);
                json.put("private", isPrivate);
                json.put("auto_init", true);

                RequestBody body = RequestBody.create(json.toString(), JSON_TYPE);
                Request req = authRequest(BASE_URL + "/user/repos")
                        .post(body)
                        .build();

                try (Response resp = client.newCall(req).execute()) {
                    String respStr = resp.body() != null ? resp.body().string() : "";
                    if (!resp.isSuccessful()) {
                        String msg = "Ошибка создания (" + resp.code() + ")";
                        try {
                            JSONObject err = new JSONObject(respStr);
                            if (err.has("message")) msg += ": " + err.getString("message");
                        } catch (Exception ignored) {}
                        postError(cb, msg);
                        return;
                    }
                    JSONObject obj = new JSONObject(respStr);
                    RepoItem created = new RepoItem(
                            obj.getString("full_name"),
                            obj.optString("default_branch", "main"),
                            obj.optBoolean("private", isPrivate),
                            obj.optString("pushed_at", obj.optString("updated_at", ""))
                    );
                    postSuccess(cb, created);
                }
            } catch (Exception e) {
                postError(cb, "Ошибка сети: " + e.getMessage());
            }
        }).start();
    }

    public void renameRepo(String repoFullName, String newName, Callback<RepoItem> cb) {
        new Thread(() -> {
            try {
                JSONObject json = new JSONObject();
                json.put("name", newName);

                RequestBody body = RequestBody.create(json.toString(), JSON_TYPE);
                Request req = authRequest(BASE_URL + "/repos/" + repoFullName)
                        .patch(body)
                        .build();

                try (Response resp = client.newCall(req).execute()) {
                    String respStr = resp.body() != null ? resp.body().string() : "";
                    if (!resp.isSuccessful()) {
                        String msg = "Ошибка переименования (" + resp.code() + ")";
                        try {
                            JSONObject err = new JSONObject(respStr);
                            if (err.has("message")) msg += ": " + err.getString("message");
                        } catch (Exception ignored) {}
                        postError(cb, msg);
                        return;
                    }
                    JSONObject obj = new JSONObject(respStr);
                    RepoItem updated = new RepoItem(
                            obj.getString("full_name"),
                            obj.optString("default_branch", "main"),
                            obj.optBoolean("private", false),
                            obj.optString("pushed_at", obj.optString("updated_at", ""))
                    );
                    postSuccess(cb, updated);
                }
            } catch (Exception e) {
                postError(cb, "Ошибка сети: " + e.getMessage());
            }
        }).start();
    }

    public void getContents(String repo, String path, Callback<List<ContentItem>> cb) {
        new Thread(() -> {
            try {
                String encoded = encodePath(path);
                String url = BASE_URL + "/repos/" + repo + "/contents" + (encoded.isEmpty() ? "" : "/" + encoded);
                Request req = authRequest(url).build();
                try (Response resp = client.newCall(req).execute()) {
                    String body = resp.body() != null ? resp.body().string() : "";
                    if (!resp.isSuccessful()) {
                        postError(cb, "Ошибка открытия папки (" + resp.code() + ")");
                        return;
                    }
                    JSONArray arr = new JSONArray(body);
                    List<ContentItem> list = new ArrayList<>();
                    for (int i = 0; i < arr.length(); i++) {
                        JSONObject o = arr.getJSONObject(i);
                        list.add(new ContentItem(
                                o.getString("name"),
                                o.getString("path"),
                                o.getString("type"),
                                o.optString("sha", ""),
                                o.optLong("size", 0L)
                        ));
                    }
                    Collections.sort(list, (a, b) -> {
                        boolean d1 = "dir".equals(a.type);
                        boolean d2 = "dir".equals(b.type);
                        if (d1 != d2) return d1 ? -1 : 1;
                        return a.name.compareToIgnoreCase(b.name);
                    });
                    postSuccess(cb, list);
                }
            } catch (Exception e) {
                postError(cb, "Ошибка сети: " + e.getMessage());
            }
        }).start();
    }

    public void getFileContent(String repo, String path, Callback<FileData> cb) {
        getFileContent(repo, path, null, cb);
    }

    public void getFileContent(String repo, String path, String ref, Callback<FileData> cb) {
        new Thread(() -> {
            try {
                String url = BASE_URL + "/repos/" + repo + "/contents/" + encodePath(path);
                if (ref != null && !ref.trim().isEmpty()) {
                    url += "?ref=" + android.net.Uri.encode(ref.trim());
                }
                Request req = authRequest(url).build();
                try (Response resp = client.newCall(req).execute()) {
                    String body = resp.body() != null ? resp.body().string() : "";
                    if (!resp.isSuccessful()) {
                        postError(cb, "Не удалось прочитать файл (" + resp.code() + ")");
                        return;
                    }
                    JSONObject obj = new JSONObject(body);
                    String sha = obj.optString("sha", "");
                    String rawContent = obj.optString("content", "");
                    String lower = path.toLowerCase();
                    boolean isBinaryImg = lower.endsWith(".png") || lower.endsWith(".jpg")
                            || lower.endsWith(".jpeg") || lower.endsWith(".webp") || lower.endsWith(".gif");

                    if (isBinaryImg) {
                        postSuccess(cb, new FileData(rawContent, sha));
                    } else {
                        String clean = rawContent.replaceAll("\\s+", "");
                        byte[] decoded = Base64.decode(clean, Base64.DEFAULT);
                        postSuccess(cb, new FileData(new String(decoded, StandardCharsets.UTF_8), sha));
                    }
                }
            } catch (Exception e) {
                postError(cb, "Ошибка чтения файла: " + e.getMessage());
            }
        }).start();
    }

    public void uploadFile(String repo, String path, byte[] bytes, String knownSha, String message, Callback<String> cb) {
        new Thread(() -> {
            try {
                String url = BASE_URL + "/repos/" + repo + "/contents/" + encodePath(path);
                String sha = knownSha;
                if (sha == null || sha.isEmpty()) {
                    Request checkReq = authRequest(url).build();
                    try (Response checkResp = client.newCall(checkReq).execute()) {
                        if (checkResp.isSuccessful() && checkResp.body() != null) {
                            JSONObject existing = new JSONObject(checkResp.body().string());
                            sha = existing.optString("sha", "");
                        }
                    } catch (Exception ignored) {}
                }

                JSONObject json = new JSONObject();
                json.put("message", (message == null || message.isEmpty()) ? "Update " + path : message);
                json.put("content", Base64.encodeToString(bytes, Base64.NO_WRAP));
                if (sha != null && !sha.isEmpty()) {
                    json.put("sha", sha);
                }

                RequestBody body = RequestBody.create(json.toString(), JSON_TYPE);
                Request putReq = authRequest(url).put(body).build();
                try (Response resp = client.newCall(putReq).execute()) {
                    String respStr = resp.body() != null ? resp.body().string() : "";
                    if (!resp.isSuccessful()) {
                        postError(cb, "Ошибка загрузки (" + resp.code() + ")");
                        return;
                    }
                    String newSha = "";
                    try {
                        JSONObject resObj = new JSONObject(respStr);
                        if (resObj.has("content")) {
                            newSha = resObj.getJSONObject("content").optString("sha", "");
                        }
                    } catch (Exception ignored) {}
                    postSuccess(cb, newSha);
                }
            } catch (Exception e) {
                postError(cb, "Ошибка сети: " + e.getMessage());
            }
        }).start();
    }

    public void uploadLargeFileStream(String repo, String branch, String path, InputStream inputStream, File cacheDir, String message, Callback<String> cb) {
        new Thread(() -> {
            File tempJson = null;
            try {
                if (inputStream == null) {
                    postError(cb, "Не удалось открыть поток файла");
                    return;
                }
                File dir = (cacheDir != null && cacheDir.exists()) ? cacheDir : new File(System.getProperty("java.io.tmpdir", "/tmp"));
                tempJson = new File(dir, "blob_upload_" + System.currentTimeMillis() + ".json");

                try (InputStream in = inputStream;
                     BufferedOutputStream bos = new BufferedOutputStream(new FileOutputStream(tempJson), 16384)) {
                    bos.write("{\"encoding\":\"base64\",\"content\":\"".getBytes(StandardCharsets.UTF_8));
                    bos.flush();
                    Base64OutputStream b64Out = new Base64OutputStream(bos, Base64.NO_WRAP | Base64.NO_CLOSE);
                    byte[] buf = new byte[8192];
                    int len;
                    while ((len = in.read(buf)) != -1) {
                        b64Out.write(buf, 0, len);
                    }
                    b64Out.flush();
                    b64Out.close();
                    bos.write("\"}".getBytes(StandardCharsets.UTF_8));
                    bos.flush();
                }

                // 1. Create Git Blob (streaming from tempJson file)
                RequestBody blobBody = RequestBody.create(tempJson, JSON_TYPE);
                Request blobReq = authRequest(BASE_URL + "/repos/" + repo + "/git/blobs")
                        .post(blobBody)
                        .build();
                String blobSha;
                try (Response resp = client.newCall(blobReq).execute()) {
                    String respStr = resp.body() != null ? resp.body().string() : "";
                    if (!resp.isSuccessful()) {
                        String msg = "Ошибка загрузки blob (" + resp.code() + ")";
                        try {
                            JSONObject err = new JSONObject(respStr);
                            if (err.has("message")) msg += ": " + err.getString("message");
                        } catch (Exception ignored) {}
                        postError(cb, msg);
                        return;
                    }
                    blobSha = new JSONObject(respStr).getString("sha");
                }

                // 2. Resolve target branch
                String targetBranch = (branch == null || branch.trim().isEmpty()) ? "" : branch.trim();
                if (targetBranch.isEmpty()) {
                    try (Response r = client.newCall(authRequest(BASE_URL + "/repos/" + repo).build()).execute()) {
                        if (r.isSuccessful() && r.body() != null) {
                            targetBranch = new JSONObject(r.body().string()).optString("default_branch", "main");
                        } else {
                            targetBranch = "main";
                        }
                    }
                }

                // 3. Get current HEAD commit SHA
                String headCommitSha;
                Request refReq = authRequest(BASE_URL + "/repos/" + repo + "/git/ref/heads/" + encodePath(targetBranch)).build();
                try (Response refResp = client.newCall(refReq).execute()) {
                    String refStr = refResp.body() != null ? refResp.body().string() : "";
                    if (!refResp.isSuccessful()) {
                        postError(cb, "Ошибка чтения ветки " + targetBranch + " (" + refResp.code() + ")");
                        return;
                    }
                    headCommitSha = new JSONObject(refStr).getJSONObject("object").getString("sha");
                }

                // 4. Get base tree SHA from HEAD commit
                String baseTreeSha;
                Request commitGetReq = authRequest(BASE_URL + "/repos/" + repo + "/git/commits/" + headCommitSha).build();
                try (Response cResp = client.newCall(commitGetReq).execute()) {
                    String cStr = cResp.body() != null ? cResp.body().string() : "";
                    if (!cResp.isSuccessful()) {
                        postError(cb, "Ошибка чтения коммита (" + cResp.code() + ")");
                        return;
                    }
                    baseTreeSha = new JSONObject(cStr).getJSONObject("tree").getString("sha");
                }

                // 5. Create new tree with the uploaded blob
                JSONObject treeEntry = new JSONObject();
                treeEntry.put("path", path);
                treeEntry.put("mode", "100644");
                treeEntry.put("type", "blob");
                treeEntry.put("sha", blobSha);

                JSONArray treeArr = new JSONArray();
                treeArr.put(treeEntry);

                JSONObject treePayload = new JSONObject();
                treePayload.put("base_tree", baseTreeSha);
                treePayload.put("tree", treeArr);

                String newTreeSha;
                Request treePostReq = authRequest(BASE_URL + "/repos/" + repo + "/git/trees")
                        .post(RequestBody.create(treePayload.toString(), JSON_TYPE))
                        .build();
                try (Response tResp = client.newCall(treePostReq).execute()) {
                    String tStr = tResp.body() != null ? tResp.body().string() : "";
                    if (!tResp.isSuccessful()) {
                        postError(cb, "Ошибка создания дерева (" + tResp.code() + ")");
                        return;
                    }
                    newTreeSha = new JSONObject(tStr).getString("sha");
                }

                // 6. Create new commit
                JSONArray parents = new JSONArray();
                parents.put(headCommitSha);

                JSONObject commitPayload = new JSONObject();
                commitPayload.put("message", (message == null || message.isEmpty()) ? "Upload " + path : message);
                commitPayload.put("tree", newTreeSha);
                commitPayload.put("parents", parents);

                String newCommitSha;
                Request commitPostReq = authRequest(BASE_URL + "/repos/" + repo + "/git/commits")
                        .post(RequestBody.create(commitPayload.toString(), JSON_TYPE))
                        .build();
                try (Response cpResp = client.newCall(commitPostReq).execute()) {
                    String cpStr = cpResp.body() != null ? cpResp.body().string() : "";
                    if (!cpResp.isSuccessful()) {
                        postError(cb, "Ошибка создания коммита (" + cpResp.code() + ")");
                        return;
                    }
                    newCommitSha = new JSONObject(cpStr).getString("sha");
                }

                // 7. Update branch ref
                JSONObject refUpdate = new JSONObject();
                refUpdate.put("sha", newCommitSha);
                refUpdate.put("force", false);

                Request refPatchReq = authRequest(BASE_URL + "/repos/" + repo + "/git/refs/heads/" + encodePath(targetBranch))
                        .patch(RequestBody.create(refUpdate.toString(), JSON_TYPE))
                        .build();
                try (Response rpResp = client.newCall(refPatchReq).execute()) {
                    if (!rpResp.isSuccessful()) {
                        postError(cb, "Ошибка обновления ветки (" + rpResp.code() + ")");
                        return;
                    }
                }

                postSuccess(cb, blobSha);
            } catch (Exception e) {
                postError(cb, "Ошибка потоковой загрузки: " + e.getMessage());
            } finally {
                if (tempJson != null && tempJson.exists()) {
                    tempJson.delete();
                }
            }
        }).start();
    }

    public void deleteFile(String repo, String path, String sha, String message, Callback<Void> cb) {
        new Thread(() -> {
            try {
                String url = BASE_URL + "/repos/" + repo + "/contents/" + encodePath(path);
                JSONObject json = new JSONObject();
                json.put("message", (message == null || message.isEmpty()) ? "Delete " + path : message);
                json.put("sha", sha);

                RequestBody body = RequestBody.create(json.toString(), JSON_TYPE);
                Request req = authRequest(url).delete(body).build();
                try (Response resp = client.newCall(req).execute()) {
                    if (!resp.isSuccessful()) {
                        postError(cb, "Ошибка удаления (" + resp.code() + ")");
                        return;
                    }
                    postSuccess(cb, null);
                }
            } catch (Exception e) {
                postError(cb, "Ошибка сети: " + e.getMessage());
            }
        }).start();
    }

    public void renameFile(String repo, String oldPath, String newPath, Callback<Void> cb) {
        new Thread(() -> {
            try {
                String oldUrl = BASE_URL + "/repos/" + repo + "/contents/" + encodePath(oldPath);
                Request getReq = authRequest(oldUrl).build();
                String oldSha;
                String base64Content;
                try (Response getResp = client.newCall(getReq).execute()) {
                    if (!getResp.isSuccessful() || getResp.body() == null) {
                        postError(cb, "Не удалось прочитать исходный файл (" + getResp.code() + ")");
                        return;
                    }
                    JSONObject obj = new JSONObject(getResp.body().string());
                    oldSha = obj.getString("sha");
                    base64Content = obj.getString("content").replaceAll("\\s+", "");
                }

                String newUrl = BASE_URL + "/repos/" + repo + "/contents/" + encodePath(newPath);
                String targetSha = "";
                try (Response checkResp = client.newCall(authRequest(newUrl).build()).execute()) {
                    if (checkResp.isSuccessful() && checkResp.body() != null) {
                        targetSha = new JSONObject(checkResp.body().string()).optString("sha", "");
                    }
                } catch (Exception ignored) {}

                JSONObject putJson = new JSONObject();
                putJson.put("message", "Move " + oldPath + " -> " + newPath);
                putJson.put("content", base64Content);
                if (!targetSha.isEmpty()) putJson.put("sha", targetSha);

                try (Response putResp = client.newCall(authRequest(newUrl).put(RequestBody.create(putJson.toString(), JSON_TYPE)).build()).execute()) {
                    if (!putResp.isSuccessful()) {
                        postError(cb, "Ошибка создания нового пути (" + putResp.code() + ")");
                        return;
                    }
                }

                JSONObject delJson = new JSONObject();
                delJson.put("message", "Remove old path " + oldPath);
                delJson.put("sha", oldSha);
                try (Response delResp = client.newCall(authRequest(oldUrl).delete(RequestBody.create(delJson.toString(), JSON_TYPE)).build()).execute()) {
                    if (!delResp.isSuccessful()) {
                        postError(cb, "Файл скопирован, но старый не удалён (" + delResp.code() + ")");
                        return;
                    }
                }
                postSuccess(cb, null);
            } catch (Exception e) {
                postError(cb, "Ошибка перемещения: " + e.getMessage());
            }
        }).start();
    }

    public void getRepoFolders(String repo, Callback<List<String>> cb) {
        new Thread(() -> {
            try {
                Request repoReq = authRequest(BASE_URL + "/repos/" + repo).build();
                String branch = "main";
                try (Response r = client.newCall(repoReq).execute()) {
                    if (r.isSuccessful() && r.body() != null) {
                        branch = new JSONObject(r.body().string()).optString("default_branch", "main");
                    }
                }
                Request treeReq = authRequest(BASE_URL + "/repos/" + repo + "/git/trees/" + branch + "?recursive=1").build();
                try (Response tr = client.newCall(treeReq).execute()) {
                    if (!tr.isSuccessful() || tr.body() == null) {
                        postSuccess(cb, new ArrayList<>());
                        return;
                    }
                    JSONObject obj = new JSONObject(tr.body().string());
                    JSONArray tree = obj.optJSONArray("tree");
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
                }
            } catch (Exception e) {
                postError(cb, e.getMessage());
            }
        }).start();
    }


    public void searchRepoFiles(String repo, String branch, Callback<List<ContentItem>> cb) {
        new Thread(() -> {
            try {
                String targetBranch = (branch == null || branch.trim().isEmpty()) ? "main" : branch.trim();
                Request treeReq = authRequest(BASE_URL + "/repos/" + repo + "/git/trees/" + encodePath(targetBranch) + "?recursive=1").build();
                try (Response tr = client.newCall(treeReq).execute()) {
                    if (!tr.isSuccessful() || tr.body() == null) {
                        Request repoReq = authRequest(BASE_URL + "/repos/" + repo).build();
                        try (Response rr = client.newCall(repoReq).execute()) {
                            if (rr.isSuccessful() && rr.body() != null) {
                                String fallbackBranch = new JSONObject(rr.body().string()).optString("default_branch", "main");
                                if (!fallbackBranch.equals(targetBranch)) {
                                    Request retryReq = authRequest(BASE_URL + "/repos/" + repo + "/git/trees/" + encodePath(fallbackBranch) + "?recursive=1").build();
                                    try (Response retryResp = client.newCall(retryReq).execute()) {
                                        if (retryResp.isSuccessful() && retryResp.body() != null) {
                                            parseTreeBlobs(retryResp.body().string(), cb);
                                            return;
                                        }
                                    }
                                }
                            }
                        }
                        postError(cb, "Ошибка чтения дерева файлов (" + tr.code() + ")");
                        return;
                    }
                    parseTreeBlobs(tr.body().string(), cb);
                }
            } catch (Exception e) {
                postError(cb, "Ошибка поиска: " + e.getMessage());
            }
        }).start();
    }

    private void parseTreeBlobs(String body, Callback<List<ContentItem>> cb) throws Exception {
        JSONObject obj = new JSONObject(body);
        JSONArray tree = obj.optJSONArray("tree");
        List<ContentItem> files = new ArrayList<>();
        if (tree != null) {
            for (int i = 0; i < tree.length(); i++) {
                JSONObject node = tree.getJSONObject(i);
                if ("blob".equals(node.optString("type"))) {
                    String p = node.getString("path");
                    String name = p.contains("/") ? p.substring(p.lastIndexOf('/') + 1) : p;
                    files.add(new ContentItem(
                            name,
                            p,
                            "file",
                            node.optString("sha", ""),
                            node.optLong("size", 0L)
                    ));
                }
            }
        }
        Collections.sort(files, (a, b) -> a.name.compareToIgnoreCase(b.name));
        postSuccess(cb, files);
    }

    public void getFolderFiles(String repo, String folderPath, Callback<List<ContentItem>> cb) {
        new Thread(() -> {
            try {
                Request repoReq = authRequest(BASE_URL + "/repos/" + repo).build();
                String branch = "main";
                try (Response r = client.newCall(repoReq).execute()) {
                    if (r.isSuccessful() && r.body() != null) {
                        branch = new JSONObject(r.body().string()).optString("default_branch", "main");
                    }
                }
                Request treeReq = authRequest(BASE_URL + "/repos/" + repo + "/git/trees/" + branch + "?recursive=1").build();
                try (Response tr = client.newCall(treeReq).execute()) {
                    if (!tr.isSuccessful() || tr.body() == null) {
                        postError(cb, "Ошибка чтения дерева файлов (" + tr.code() + ")");
                        return;
                    }
                    JSONObject obj = new JSONObject(tr.body().string());
                    JSONArray tree = obj.optJSONArray("tree");
                    List<ContentItem> files = new ArrayList<>();
                    String prefix = folderPath + "/";
                    if (tree != null) {
                        for (int i = 0; i < tree.length(); i++) {
                            JSONObject node = tree.getJSONObject(i);
                            String p = node.getString("path");
                            if ("blob".equals(node.optString("type")) && p.startsWith(prefix)) {
                                String name = p.contains("/") ? p.substring(p.lastIndexOf('/') + 1) : p;
                                files.add(new ContentItem(name, p, "file", node.optString("sha", ""), node.optLong("size", 0L)));
                            }
                        }
                    }
                    postSuccess(cb, files);
                }
            } catch (Exception e) {
                postError(cb, "Ошибка: " + e.getMessage());
            }
        }).start();
    }

    public void getWorkflowRuns(String repo, Callback<List<WorkflowRun>> cb) {
        new Thread(() -> {
            try {
                Request req = authRequest(BASE_URL + "/repos/" + repo + "/actions/runs?per_page=15").build();
                try (Response resp = client.newCall(req).execute()) {
                    String body = resp.body() != null ? resp.body().string() : "";
                    if (!resp.isSuccessful()) {
                        postError(cb, "Ошибка Actions (" + resp.code() + ")");
                        return;
                    }
                    JSONObject obj = new JSONObject(body);
                    JSONArray arr = obj.optJSONArray("workflow_runs");
                    List<WorkflowRun> list = new ArrayList<>();
                    if (arr != null) {
                        for (int i = 0; i < arr.length(); i++) {
                            JSONObject o = arr.getJSONObject(i);
                            String commitMsg = "";
                            if (o.has("head_commit") && !o.isNull("head_commit")) {
                                commitMsg = o.getJSONObject("head_commit").optString("message", "");
                            }
                            list.add(new WorkflowRun(
                                    o.getLong("id"),
                                    o.optLong("workflow_id", 0L),
                                    o.optString("name", "Build"),
                                    o.optString("status", ""),
                                    o.optString("conclusion", ""),
                                    commitMsg,
                                    o.optString("head_branch", "main"),
                                    o.optString("created_at", "")
                            ));
                        }
                    }
                    postSuccess(cb, list);
                }
            } catch (Exception e) {
                postError(cb, "Ошибка сети: " + e.getMessage());
            }
        }).start();
    }

    public void cancelWorkflowRun(String repo, long runId, Callback<Void> cb) {
        new Thread(() -> {
            try {
                Request req = authRequest(BASE_URL + "/repos/" + repo + "/actions/runs/" + runId + "/cancel")
                        .post(RequestBody.create("", JSON_TYPE))
                        .build();
                try (Response resp = client.newCall(req).execute()) {
                    if (!resp.isSuccessful() && resp.code() != 202) {
                        postError(cb, "Ошибка отмены сборки (" + resp.code() + ")");
                        return;
                    }
                    postSuccess(cb, null);
                }
            } catch (Exception e) {
                postError(cb, "Ошибка сети: " + e.getMessage());
            }
        }).start();
    }

    public void getPreviousCommit(String repo, String branch, PreviousCommitCallback cb) {
        new Thread(() -> {
            try {
                Request req = authRequest(BASE_URL + "/repos/" + repo + "/commits?sha=" + android.net.Uri.encode(branch) + "&per_page=2").build();
                try (Response resp = client.newCall(req).execute()) {
                    String body = resp.body() != null ? resp.body().string() : "";
                    if (!resp.isSuccessful()) {
                        postCommitError(cb, "Ошибка чтения коммитов (" + resp.code() + ")");
                        return;
                    }
                    JSONArray arr = new JSONArray(body);
                    if (arr.length() < 2) {
                        postCommitError(cb, "Нет предыдущего коммита для отката");
                        return;
                    }
                    JSONObject prev = arr.getJSONObject(1);
                    String sha = prev.optString("sha", "");
                    String msg = "";
                    if (prev.has("commit") && !prev.isNull("commit")) {
                        msg = prev.getJSONObject("commit").optString("message", "");
                    }
                    if (sha.isEmpty()) {
                        postCommitError(cb, "Не удалось получить SHA предыдущего коммита");
                        return;
                    }
                    postCommit(cb, sha, msg);
                }
            } catch (Exception e) {
                postCommitError(cb, "Ошибка сети: " + e.getMessage());
            }
        }).start();
    }

    public void resetBranchToCommit(String repo, String branch, String targetSha, Callback<Void> cb) {
        new Thread(() -> {
            try {
                JSONObject json = new JSONObject();
                json.put("sha", targetSha);
                json.put("force", true);

                Request req = authRequest(BASE_URL + "/repos/" + repo + "/git/refs/heads/" + encodePath(branch))
                        .patch(RequestBody.create(json.toString(), JSON_TYPE))
                        .build();
                try (Response resp = client.newCall(req).execute()) {
                    if (!resp.isSuccessful()) {
                        postError(cb, "Ошибка отката ветки (" + resp.code() + ")");
                        return;
                    }
                    postSuccess(cb, null);
                }
            } catch (Exception e) {
                postError(cb, "Ошибка сети: " + e.getMessage());
            }
        }).start();
    }

    public void getWorkflows(String repo, Callback<List<WorkflowItem>> cb) {
        new Thread(() -> {
            try {
                Request req = authRequest(BASE_URL + "/repos/" + repo + "/actions/workflows?per_page=50").build();
                try (Response resp = client.newCall(req).execute()) {
                    String body = resp.body() != null ? resp.body().string() : "";
                    if (!resp.isSuccessful()) {
                        postError(cb, "Ошибка загрузки workflow (" + resp.code() + ")");
                        return;
                    }
                    JSONObject obj = new JSONObject(body);
                    JSONArray arr = obj.optJSONArray("workflows");
                    List<WorkflowItem> list = new ArrayList<>();
                    if (arr != null) {
                        for (int i = 0; i < arr.length(); i++) {
                            JSONObject o = arr.getJSONObject(i);
                            list.add(new WorkflowItem(
                                    o.getLong("id"),
                                    o.optString("name", "Workflow"),
                                    o.optString("path", ""),
                                    o.optString("state", "active")
                            ));
                        }
                    }
                    postSuccess(cb, list);
                }
            } catch (Exception e) {
                postError(cb, "Ошибка сети: " + e.getMessage());
            }
        }).start();
    }

    public void getBranches(String repo, Callback<List<BranchItem>> cb) {
        new Thread(() -> {
            try {
                Request req = authRequest(BASE_URL + "/repos/" + repo + "/branches?per_page=100").build();
                try (Response resp = client.newCall(req).execute()) {
                    String body = resp.body() != null ? resp.body().string() : "";
                    if (!resp.isSuccessful()) {
                        postError(cb, "Ошибка загрузки веток (" + resp.code() + ")");
                        return;
                    }
                    JSONArray arr = new JSONArray(body);
                    List<BranchItem> list = new ArrayList<>();
                    for (int i = 0; i < arr.length(); i++) {
                        JSONObject o = arr.getJSONObject(i);
                        list.add(new BranchItem(
                                o.getString("name"),
                                o.optBoolean("protected", false)
                        ));
                    }
                    postSuccess(cb, list);
                }
            } catch (Exception e) {
                postError(cb, "Ошибка сети: " + e.getMessage());
            }
        }).start();
    }

    public void triggerWorkflowDispatchWithInputs(String repo, long workflowId, String ref, JSONObject inputs, Callback<Void> cb) {
        new Thread(() -> {
            try {
                JSONObject json = new JSONObject();
                json.put("ref", ref);
                if (inputs != null && inputs.length() > 0) {
                    json.put("inputs", inputs);
                }

                Request req = authRequest(BASE_URL + "/repos/" + repo + "/actions/workflows/" + workflowId + "/dispatches")
                        .post(RequestBody.create(json.toString(), JSON_TYPE))
                        .build();
                try (Response resp = client.newCall(req).execute()) {
                    if (!resp.isSuccessful() && resp.code() != 204) {
                        String msg = "Ошибка запуска workflow (" + resp.code() + ")";
                        try {
                            String errBody = resp.body() != null ? resp.body().string() : "";
                            JSONObject errJson = new JSONObject(errBody);
                            if (errJson.has("message")) msg += ": " + errJson.getString("message");
                        } catch (Exception ignored) {}
                        postError(cb, msg);
                        return;
                    }
                    postSuccess(cb, null);
                }
            } catch (Exception e) {
                postError(cb, "Ошибка сети: " + e.getMessage());
            }
        }).start();
    }

    public void triggerWorkflowDispatch(String repo, long workflowId, String ref, Callback<Void> cb) {
        new Thread(() -> {
            try {
                JSONObject json = new JSONObject();
                json.put("ref", ref);

                Request req = authRequest(BASE_URL + "/repos/" + repo + "/actions/workflows/" + workflowId + "/dispatches")
                        .post(RequestBody.create(json.toString(), JSON_TYPE))
                        .build();
                try (Response resp = client.newCall(req).execute()) {
                    if (!resp.isSuccessful() && resp.code() != 204) {
                        postError(cb, "Ошибка запуска workflow (" + resp.code() + ")");
                        return;
                    }
                    postSuccess(cb, null);
                }
            } catch (Exception e) {
                postError(cb, "Ошибка сети: " + e.getMessage());
            }
        }).start();
    }

    public void getFailedJobLog(String repo, long runId, Callback<String> cb) {
        new Thread(() -> {
            try {
                Request jobsReq = authRequest(BASE_URL + "/repos/" + repo + "/actions/runs/" + runId + "/jobs").build();
                long failedJobId = -1L;
                String failedJobName = "";
                try (Response resp = client.newCall(jobsReq).execute()) {
                    if (resp.isSuccessful() && resp.body() != null) {
                        JSONArray jobs = new JSONObject(resp.body().string()).optJSONArray("jobs");
                        if (jobs != null) {
                            for (int i = 0; i < jobs.length(); i++) {
                                JSONObject j = jobs.getJSONObject(i);
                                if ("failure".equals(j.optString("conclusion", ""))) {
                                    failedJobId = j.optLong("id", -1L);
                                    failedJobName = j.optString("name", "Job");
                                    break;
                                }
                            }
                        }
                    }
                }

                if (failedJobId == -1L) {
                    postError(cb, "Упавшие джобы не найдены");
                    return;
                }

                Request logReq = authRequest(BASE_URL + "/repos/" + repo + "/actions/jobs/" + failedJobId + "/logs").build();
                try (Response logResp = client.newCall(logReq).execute()) {
                    if (!logResp.isSuccessful() || logResp.body() == null) {
                        postError(cb, "Не удалось загрузить лог (" + logResp.code() + ")");
                        return;
                    }
                    String fullLog = logResp.body().string();
                    String buildPart = stripPostJobCleanup(fullLog);
                    String smartSummary = extractRelevantErrors(buildPart);
                    String cleanTail = stripTimestamps(
                            buildPart.length() > 5000
                                    ? buildPart.substring(buildPart.length() - 5000)
                                    : buildPart
                    );

                    StringBuilder result = new StringBuilder();
                    result.append("Job: ").append(failedJobName).append("\n\n");
                    if (!smartSummary.isEmpty()) {
                        result.append("=== ОШИБКИ ===\n").append(smartSummary).append("\n\n");
                    }
                    result.append("=== КОНЕЦ СБОРКИ ===\n").append(cleanTail);
                    postSuccess(cb, result.toString());
                }
            } catch (Exception e) {
                postError(cb, "Ошибка чтения лога: " + e.getMessage());
            }
        }).start();
    }

    private String stripPostJobCleanup(String fullLog) {
        if (fullLog == null || fullLog.isEmpty()) return "";
        int cutIdx = fullLog.indexOf("Post job cleanup.");
        if (cutIdx > 0) {
            return fullLog.substring(0, cutIdx);
        }
        int daemonIdx = fullLog.indexOf("Stopping Gradle daemons");
        if (daemonIdx > 0) {
            return fullLog.substring(0, daemonIdx);
        }
        return fullLog;
    }

    private String stripTimestamps(String text) {
        if (text == null || text.isEmpty()) return "";
        return text.replaceAll("(?m)^\\d{4}-\\d{2}-\\d{2}T[\\d:.]+Z\\s*", "").trim();
    }

    private String extractRelevantErrors(String log) {
        if (log == null || log.isEmpty()) return "";
        String[] lines = log.split("\\R");
        boolean[] mark = new boolean[lines.length];

        for (int i = 0; i < lines.length; i++) {
            String l = lines[i];
            String lower = l.toLowerCase(Locale.ROOT);
            boolean hit = l.contains("error:")
                    || l.contains("FAILURE:")
                    || l.contains("Execution failed")
                    || l.contains("* What went wrong:")
                    || l.contains(" FAILED")
                    || l.contains("e: file://")
                    || lower.contains("cannot find symbol")
                    || lower.contains("does not exist")
                    || lower.contains("unreported exception")
                    || lower.contains("incompatible types")
                    || lower.contains("aapt2")
                    || lower.contains("android resource linking failed")
                    || lower.contains("duplicate class")
                    || lower.contains("compilation failed");

            if (hit) {
                int from = Math.max(0, i - 2);
                int to = Math.min(lines.length - 1, i + 6);
                for (int k = from; k <= to; k++) {
                    mark[k] = true;
                }
            }
        }

        StringBuilder sb = new StringBuilder();
        int count = 0;
        for (int i = 0; i < lines.length; i++) {
            if (!mark[i]) continue;
            String clean = lines[i].replaceFirst("^\\d{4}-\\d{2}-\\d{2}T[\\d:.]+Z\\s*", "");
            sb.append(clean).append('\n');
            count++;
            if (count >= 120 || sb.length() > 7000) break;
        }
        return sb.toString().trim();
    }

    public void getPagesInfo(String repo, Callback<PagesInfo> cb) {
        new Thread(() -> {
            try {
                Request req = authRequest(BASE_URL + "/repos/" + repo + "/pages").build();
                try (Response resp = client.newCall(req).execute()) {
                    if (resp.code() == 404) {
                        postSuccess(cb, new PagesInfo(false, "", "", ""));
                        return;
                    }
                    String body = resp.body() != null ? resp.body().string() : "";
                    if (!resp.isSuccessful()) {
                        postError(cb, "Ошибка проверки GitHub Pages (" + resp.code() + ")");
                        return;
                    }
                    JSONObject obj = new JSONObject(body);
                    String url = obj.optString("html_url", "");
                    String br = "";
                    String p = "/";
                    if (obj.has("source") && !obj.isNull("source")) {
                        JSONObject src = obj.getJSONObject("source");
                        br = src.optString("branch", "");
                        p = src.optString("path", "/");
                    }
                    postSuccess(cb, new PagesInfo(true, url, br, p));
                }
            } catch (Exception e) {
                postError(cb, "Ошибка сети: " + e.getMessage());
            }
        }).start();
    }

    public void enablePages(String repo, String branch, String path, Callback<PagesInfo> cb) {
        new Thread(() -> {
            try {
                String targetBranch = (branch == null || branch.trim().isEmpty()) ? "main" : branch.trim();
                String targetPath = (path == null || path.trim().isEmpty()) ? "/" : path.trim();

                JSONObject source = new JSONObject();
                source.put("branch", targetBranch);
                source.put("path", targetPath);

                JSONObject json = new JSONObject();
                json.put("source", source);

                RequestBody body = RequestBody.create(json.toString(), JSON_TYPE);
                Request req = authRequest(BASE_URL + "/repos/" + repo + "/pages")
                        .post(body)
                        .build();

                try (Response resp = client.newCall(req).execute()) {
                    String respStr = resp.body() != null ? resp.body().string() : "";
                    if (resp.code() == 409) {
                        // Already enabled -> update source via PUT
                        Request putReq = authRequest(BASE_URL + "/repos/" + repo + "/pages")
                                .put(RequestBody.create(json.toString(), JSON_TYPE))
                                .build();
                        try (Response putResp = client.newCall(putReq).execute()) {
                            if (!putResp.isSuccessful() && putResp.code() != 204) {
                                postError(cb, "Ошибка обновления Pages (" + putResp.code() + ")");
                                return;
                            }
                        }
                        getPagesInfo(repo, cb);
                        return;
                    }
                    if (!resp.isSuccessful() && resp.code() != 201) {
                        String msg = "Ошибка включения Pages (" + resp.code() + ")";
                        try {
                            JSONObject err = new JSONObject(respStr);
                            if (err.has("message")) msg += ": " + err.getString("message");
                        } catch (Exception ignored) {}
                        postError(cb, msg);
                        return;
                    }
                    JSONObject obj = new JSONObject(respStr);
                    String url = obj.optString("html_url", "");
                    postSuccess(cb, new PagesInfo(true, url, targetBranch, targetPath));
                }
            } catch (Exception e) {
                postError(cb, "Ошибка сети: " + e.getMessage());
            }
        }).start();
    }

    public void getRepoArtifacts(String repo, Callback<List<RepoArtifactItem>> cb) {
        new Thread(() -> {
            try {
                Request req = authRequest(BASE_URL + "/repos/" + repo + "/actions/artifacts?per_page=100").build();
                try (Response resp = client.newCall(req).execute()) {
                    String body = resp.body() != null ? resp.body().string() : "";
                    if (!resp.isSuccessful()) {
                        postError(cb, "Ошибка загрузки артефактов (" + resp.code() + ")");
                        return;
                    }
                    JSONObject obj = new JSONObject(body);
                    JSONArray arr = obj.optJSONArray("artifacts");
                    List<RepoArtifactItem> list = new ArrayList<>();
                    if (arr != null) {
                        for (int i = 0; i < arr.length(); i++) {
                            JSONObject o = arr.getJSONObject(i);
                            if (o.optBoolean("expired", false)) continue;
                            long runId = 0L;
                            if (o.has("workflow_run") && !o.isNull("workflow_run")) {
                                runId = o.getJSONObject("workflow_run").optLong("id", 0L);
                            }
                            list.add(new RepoArtifactItem(
                                    o.getLong("id"),
                                    o.optString("name", "artifact"),
                                    o.optLong("size_in_bytes", 0L),
                                    o.optString("created_at", ""),
                                    o.optBoolean("expired", false),
                                    runId
                            ));
                        }
                    }
                    postSuccess(cb, list);
                }
            } catch (Exception e) {
                postError(cb, "Ошибка сети: " + e.getMessage());
            }
        }).start();
    }

    public void deleteArtifact(String repo, long artifactId, Callback<Void> cb) {
        new Thread(() -> {
            try {
                Request req = authRequest(BASE_URL + "/repos/" + repo + "/actions/artifacts/" + artifactId)
                        .delete()
                        .build();
                try (Response resp = client.newCall(req).execute()) {
                    if (!resp.isSuccessful() && resp.code() != 204) {
                        postError(cb, "Ошибка удаления артефакта (" + resp.code() + ")");
                        return;
                    }
                    postSuccess(cb, null);
                }
            } catch (Exception e) {
                postError(cb, "Ошибка сети: " + e.getMessage());
            }
        }).start();
    }

    public void getActionsCaches(String repo, Callback<List<ActionsCacheItem>> cb) {
        new Thread(() -> {
            try {
                Request req = authRequest(BASE_URL + "/repos/" + repo + "/actions/caches?per_page=100").build();
                try (Response resp = client.newCall(req).execute()) {
                    String body = resp.body() != null ? resp.body().string() : "";
                    if (!resp.isSuccessful()) {
                        postError(cb, "Ошибка загрузки кэшей (" + resp.code() + ")");
                        return;
                    }
                    JSONObject obj = new JSONObject(body);
                    JSONArray arr = obj.optJSONArray("actions_caches");
                    List<ActionsCacheItem> list = new ArrayList<>();
                    if (arr != null) {
                        for (int i = 0; i < arr.length(); i++) {
                            JSONObject o = arr.getJSONObject(i);
                            list.add(new ActionsCacheItem(
                                    o.getLong("id"),
                                    o.optString("key", "cache"),
                                    o.optLong("size_in_bytes", 0L),
                                    o.optString("created_at", ""),
                                    o.optString("last_accessed_at", "")
                            ));
                        }
                    }
                    postSuccess(cb, list);
                }
            } catch (Exception e) {
                postError(cb, "Ошибка сети: " + e.getMessage());
            }
        }).start();
    }

    public void deleteActionsCache(String repo, long cacheId, Callback<Void> cb) {
        new Thread(() -> {
            try {
                Request req = authRequest(BASE_URL + "/repos/" + repo + "/actions/caches/" + cacheId)
                        .delete()
                        .build();
                try (Response resp = client.newCall(req).execute()) {
                    if (!resp.isSuccessful() && resp.code() != 204) {
                        postError(cb, "Ошибка удаления кэша (" + resp.code() + ")");
                        return;
                    }
                    postSuccess(cb, null);
                }
            } catch (Exception e) {
                postError(cb, "Ошибка сети: " + e.getMessage());
            }
        }).start();
    }

    public void deleteWorkflowRun(String repo, long runId, Callback<Void> cb) {
        new Thread(() -> {
            try {
                Request req = authRequest(BASE_URL + "/repos/" + repo + "/actions/runs/" + runId)
                        .delete()
                        .build();
                try (Response resp = client.newCall(req).execute()) {
                    if (!resp.isSuccessful() && resp.code() != 204) {
                        postError(cb, "Ошибка удаления запуска (" + resp.code() + ")");
                        return;
                    }
                    postSuccess(cb, null);
                }
            } catch (Exception e) {
                postError(cb, "Ошибка сети: " + e.getMessage());
            }
        }).start();
    }

    public void getLatestReleaseApk(String repo, Callback<ReleaseAssetItem> cb) {
        new Thread(() -> {
            try {
                Request req = authRequest(BASE_URL + "/repos/" + repo + "/releases?per_page=10").build();
                try (Response resp = client.newCall(req).execute()) {
                    String body = resp.body() != null ? resp.body().string() : "";
                    if (!resp.isSuccessful()) {
                        postError(cb, "Ошибка загрузки релизов (" + resp.code() + ")");
                        return;
                    }
                    JSONArray releases = new JSONArray(body);
                    for (int i = 0; i < releases.length(); i++) {
                        JSONObject rel = releases.getJSONObject(i);
                        String tag = rel.optString("tag_name", "");
                        JSONArray assets = rel.optJSONArray("assets");
                        if (assets == null) continue;
                        for (int j = 0; j < assets.length(); j++) {
                            JSONObject asset = assets.getJSONObject(j);
                            String name = asset.optString("name", "");
                            if (name.toLowerCase(Locale.ROOT).endsWith(".apk")) {
                                String apiUrl = asset.optString("url", "");
                                if (apiUrl.isEmpty()) {
                                    apiUrl = asset.optString("browser_download_url", "");
                                }
                                postSuccess(cb, new ReleaseAssetItem(
                                        asset.optLong("id", 0L),
                                        name,
                                        asset.optLong("size", 0L),
                                        apiUrl,
                                        tag
                                ));
                                return;
                            }
                        }
                    }
                    postError(cb, "APK не найден ни в артефактах, ни в Releases");
                }
            } catch (Exception e) {
                postError(cb, "Ошибка сети: " + e.getMessage());
            }
        }).start();
    }

    public void downloadReleaseAsset(String assetApiUrl, File destFile, Callback<File> cb) {
        new Thread(() -> {
            try {
                Request req = new Request.Builder()
                        .url(assetApiUrl)
                        .header("Authorization", "Bearer " + token)
                        .header("Accept", "application/octet-stream")
                        .header("X-GitHub-Api-Version", "2022-11-28")
                        .build();
                try (Response resp = client.newCall(req).execute()) {
                    if (!resp.isSuccessful() || resp.body() == null) {
                        postError(cb, "Ошибка скачивания APK (" + resp.code() + ")");
                        return;
                    }
                    try (InputStream in = resp.body().byteStream();
                         FileOutputStream out = new FileOutputStream(destFile)) {
                        byte[] buf = new byte[8192];
                        int len;
                        while ((len = in.read(buf)) != -1) {
                            out.write(buf, 0, len);
                        }
                    }
                    postSuccess(cb, destFile);
                }
            } catch (Exception e) {
                postError(cb, "Ошибка скачивания APK: " + e.getMessage());
            }
        }).start();
    }

    public void getArtifacts(String repo, long runId, Callback<List<ArtifactItem>> cb) {
        new Thread(() -> {
            try {
                Request req = authRequest(BASE_URL + "/repos/" + repo + "/actions/runs/" + runId + "/artifacts").build();
                try (Response resp = client.newCall(req).execute()) {
                    String body = resp.body() != null ? resp.body().string() : "";
                    if (!resp.isSuccessful()) {
                        postError(cb, "Ошибка получения артефактов (" + resp.code() + ")");
                        return;
                    }
                    JSONObject obj = new JSONObject(body);
                    JSONArray arr = obj.optJSONArray("artifacts");
                    List<ArtifactItem> list = new ArrayList<>();
                    if (arr != null) {
                        for (int i = 0; i < arr.length(); i++) {
                            JSONObject o = arr.getJSONObject(i);
                            list.add(new ArtifactItem(
                                    o.getLong("id"),
                                    o.optString("name", "app-debug"),
                                    o.optLong("size_in_bytes", 0L),
                                    o.getString("archive_download_url")
                            ));
                        }
                    }
                    postSuccess(cb, list);
                }
            } catch (Exception e) {
                postError(cb, "Ошибка сети: " + e.getMessage());
            }
        }).start();
    }

    public void downloadArtifact(String url, File destFile, Callback<File> cb) {
        downloadBinaryFile(url, destFile, cb);
    }

    public void downloadRepoZip(String repo, File destFile, Callback<File> cb) {
        downloadBinaryFile(BASE_URL + "/repos/" + repo + "/zipball", destFile, cb);
    }

    private void downloadBinaryFile(String url, File destFile, Callback<File> cb) {
        new Thread(() -> {
            try {
                Request req = authRequest(url).build();
                try (Response resp = client.newCall(req).execute()) {
                    if (!resp.isSuccessful() || resp.body() == null) {
                        postError(cb, "Ошибка скачивания (" + resp.code() + ")");
                        return;
                    }
                    try (InputStream in = resp.body().byteStream();
                         FileOutputStream out = new FileOutputStream(destFile)) {
                        byte[] buf = new byte[8192];
                        int len;
                        while ((len = in.read(buf)) != -1) {
                            out.write(buf, 0, len);
                        }
                    }
                    postSuccess(cb, destFile);
                }
            } catch (Exception e) {
                postError(cb, "Ошибка скачивания: " + e.getMessage());
            }
        }).start();
    }
}