package com.gitquick.app;

import android.content.ContentValues;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Environment;
import android.provider.MediaStore;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.ProgressBar;
import android.widget.TextView;
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.appcompat.app.AlertDialog;
import androidx.appcompat.app.AppCompatActivity;
import androidx.recyclerview.widget.DividerItemDecoration;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import java.io.File;
import java.io.FileInputStream;
import java.io.OutputStream;
import java.util.ArrayList;
import java.util.List;

public class ActionsActivity extends AppCompatActivity {

    private GitHubApi api;
    private String repo;

    private ProgressBar progressBar;
    private RecyclerView recyclerActions;
    private final List<GitHubApi.WorkflowRun> runs = new ArrayList<>();
    private RunsAdapter adapter;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_actions);

        repo = getIntent().getStringExtra("repo");
        api = new GitHubApi(new PrefsManager(this).getToken());

        TextView tvTitle = findViewById(R.id.tvActionsTitle);
        Button btnRefresh = findViewById(R.id.btnRefreshActions);
        progressBar = findViewById(R.id.progressBar);
        recyclerActions = findViewById(R.id.recyclerActions);

        tvTitle.setText("Actions: " + repo);
        btnRefresh.setOnClickListener(v -> loadRuns());

        adapter = new RunsAdapter();
        recyclerActions.setLayoutManager(new LinearLayoutManager(this));
        recyclerActions.addItemDecoration(new DividerItemDecoration(this, DividerItemDecoration.VERTICAL));
        recyclerActions.setAdapter(adapter);

        loadRuns();
    }

    private void loadRuns() {
        progressBar.setVisibility(View.VISIBLE);
        api.getWorkflowRuns(repo, new GitHubApi.Callback<List<GitHubApi.WorkflowRun>>() {
            @Override
            public void onSuccess(List<GitHubApi.WorkflowRun> result) {
                progressBar.setVisibility(View.GONE);
                runs.clear();
                runs.addAll(result);
                adapter.notifyDataSetChanged();
            }

            @Override
            public void onError(String error) {
                progressBar.setVisibility(View.GONE);
                Toast.makeText(ActionsActivity.this, error, Toast.LENGTH_LONG).show();
            }
        });
    }

    private void openArtifacts(GitHubApi.WorkflowRun run) {
        progressBar.setVisibility(View.VISIBLE);
        api.getArtifacts(repo, run.id, new GitHubApi.Callback<List<GitHubApi.ArtifactItem>>() {
            @Override
            public void onSuccess(List<GitHubApi.ArtifactItem> list) {
                progressBar.setVisibility(View.GONE);
                if (list.isEmpty()) {
                    Toast.makeText(ActionsActivity.this, "Артефактов нет", Toast.LENGTH_SHORT).show();
                    return;
                }
                String[] names = new String[list.size()];
                for (int i = 0; i < list.size(); i++) {
                    long kb = list.get(i).sizeBytes / 1024;
                    names[i] = list.get(i).name + " (" + kb + " КБ)";
                }
                new AlertDialog.Builder(ActionsActivity.this)
                        .setTitle("Скачать артефакт (.zip)")
                        .setItems(names, (d, which) -> downloadArtifact(list.get(which)))
                        .show();
            }

            @Override
            public void onError(String error) {
                progressBar.setVisibility(View.GONE);
                Toast.makeText(ActionsActivity.this, error, Toast.LENGTH_LONG).show();
            }
        });
    }

    private void downloadArtifact(GitHubApi.ArtifactItem artifact) {
        progressBar.setVisibility(View.VISIBLE);
        File tempFile = new File(getCacheDir(), artifact.name + ".zip");
        api.downloadArtifact(artifact.downloadUrl, tempFile, new GitHubApi.Callback<File>() {
            @Override
            public void onSuccess(File file) {
                progressBar.setVisibility(View.GONE);
                String savedPath = saveToDownloads(file, artifact.name + ".zip");
                Toast.makeText(ActionsActivity.this, "Сохранено: " + savedPath, Toast.LENGTH_LONG).show();
            }

            @Override
            public void onError(String error) {
                progressBar.setVisibility(View.GONE);
                Toast.makeText(ActionsActivity.this, error, Toast.LENGTH_LONG).show();
            }
        });
    }

    private String saveToDownloads(File src, String fileName) {
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                ContentValues cv = new ContentValues();
                cv.put(MediaStore.Downloads.DISPLAY_NAME, fileName);
                cv.put(MediaStore.Downloads.MIME_TYPE, "application/zip");
                cv.put(MediaStore.Downloads.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS);
                Uri uri = getContentResolver().insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, cv);
                if (uri != null) {
                    try (FileInputStream in = new FileInputStream(src);
                         OutputStream out = getContentResolver().openOutputStream(uri)) {
                        byte[] buf = new byte[8192];
                        int len;
                        while ((len = in.read(buf)) != -1) out.write(buf, 0, len);
                    }
                    return "Downloads/" + fileName;
                }
            }
            return src.getAbsolutePath();
        } catch (Exception e) {
            return src.getAbsolutePath();
        }
    }

    class RunsAdapter extends RecyclerView.Adapter<RunsAdapter.VH> {
        class VH extends RecyclerView.ViewHolder {
            TextView tvIcon, tvTitle, tvSubtitle;
            VH(View v) {
                super(v);
                tvIcon = v.findViewById(R.id.tvIcon);
                tvTitle = v.findViewById(R.id.tvTitle);
                tvSubtitle = v.findViewById(R.id.tvSubtitle);
            }
        }

        @NonNull
        @Override
        public VH onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
            View v = LayoutInflater.from(parent.getContext()).inflate(R.layout.item_row, parent, false);
            return new VH(v);
        }

        @Override
        public void onBindViewHolder(@NonNull VH h, int pos) {
            GitHubApi.WorkflowRun r = runs.get(pos);
            String icon = "⏳";
            if ("completed".equals(r.status)) {
                icon = "success".equals(r.conclusion) ? "✅" : "❌";
            }
            h.tvIcon.setText(icon);
            h.tvTitle.setText(r.commitMsg.isEmpty() ? r.name : r.commitMsg);
            h.tvSubtitle.setText(r.name + " • " + r.status + (r.conclusion.isEmpty() ? "" : " (" + r.conclusion + ")"));
            h.tvSubtitle.setVisibility(View.VISIBLE);

            h.itemView.setOnClickListener(v -> openArtifacts(r));
        }

        @Override
        public int getItemCount() {
            return runs.size();
        }
    }
}
