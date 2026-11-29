package com.gitquick.app;

import android.os.Bundle;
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
import java.util.ArrayList;
import java.util.List;

public class ActionsActivity extends AppCompatActivity {

    private PrefsManager prefs;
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
        prefs = new PrefsManager(this);
        api = new GitHubApi(prefs.getToken());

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
                if (list.size() == 1) {
                    downloadAndInstall(list.get(0), run.id);
                    return;
                }
                String[] names = new String[list.size()];
                for (int i = 0; i < list.size(); i++) {
                    long kb = list.get(i).sizeBytes / 1024;
                    names[i] = list.get(i).name + " (" + kb + " КБ)";
                }
                new AlertDialog.Builder(ActionsActivity.this)
                        .setTitle("Установить APK из артефакта")
                        .setItems(names, (d, which) -> downloadAndInstall(list.get(which), run.id))
                        .show();
            }

            @Override
            public void onError(String error) {
                progressBar.setVisibility(View.GONE);
                Toast.makeText(ActionsActivity.this, error, Toast.LENGTH_LONG).show();
            }
        });
    }

    private void downloadAndInstall(GitHubApi.ArtifactItem artifact, long runId) {
        progressBar.setVisibility(View.VISIBLE);
        File tempZip = new File(getCacheDir(), artifact.name + ".zip");
        api.downloadArtifact(artifact.downloadUrl, tempZip, new GitHubApi.Callback<File>() {
            @Override
            public void onSuccess(File file) {
                progressBar.setVisibility(View.GONE);
                boolean ok = ApkInstaller.installFromZip(ActionsActivity.this, file);
                if (ok && repo.equalsIgnoreCase(prefs.getSelfRepo())) {
                    prefs.saveInstalledRunId(runId);
                }
            }

            @Override
            public void onError(String error) {
                progressBar.setVisibility(View.GONE);
                Toast.makeText(ActionsActivity.this, error, Toast.LENGTH_LONG).show();
            }
        });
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
