package com.tumuyan.ncnn.realsr;

import android.app.Activity;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.SharedPreferences;
import android.os.Bundle;
import android.view.View;
import android.widget.Toast;

import androidx.activity.OnBackPressedCallback;
import androidx.appcompat.app.AppCompatActivity;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import com.google.android.material.appbar.MaterialToolbar;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

public class LabelEditorActivity extends AppCompatActivity {

    private CommandListManager clm;
    private LabelAdapter adapter;
    private List<LabelItem> items;
    /** 进入本界面时的原始自定义标签，用于判断本次是否有未保存的改动。 */
    private Map<String, String> originalCustomLabels;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_label_editor);

        MaterialToolbar toolbar = findViewById(R.id.toolbar);
        setSupportActionBar(toolbar);
        if (getSupportActionBar() != null) {
            getSupportActionBar().setDisplayHomeAsUpEnabled(true);
            getSupportActionBar().setSubtitle(R.string.labels_subtitle);
        }

        setTitle(R.string.label_editor_title);

        // 读取 SharedPreferences 中的参数来构建 CommandListManager
        SharedPreferences sp = getSharedPreferences("config", Activity.MODE_PRIVATE);
        String extraPath = sp.getString("extraPath", "").trim();
        String extraCommand = sp.getString("extraCommand", "").trim();
        String classicalFilters = sp.getString("classicalFilters", getString(R.string.default_classical_filters));
        String magickFilters = sp.getString("magickFilters", getString(R.string.default_magick_filters));
        String[] presetLabels = getResources().getStringArray(R.array.style_array);

        clm = new CommandListManager(presetLabels, extraPath, extraCommand,
                classicalFilters.split("\\s+"), magickFilters.split("\\s+"));

        // 加载已有的自定义标签
        String customLabelsJson = sp.getString("customLabels", "");
        clm.loadCustomLabels(customLabelsJson);
        Map<String, String> customMap = clm.getCustomLabelMap();

        // 构建 LabelItem 列表
        items = new ArrayList<>();
        for (int i = 0; i < clm.getCommandCount(); i++) {
            String cmd = clm.getCommandAt(i);
            String fp = CommandListManager.commandFingerprint(cmd);
            String custom = customMap.get(fp);
            items.add(new LabelItem(cmd, fp, clm.defaultLabels[i], custom));
        }

        // 记录初始值，供返回时的“未保存改动”确认使用
        originalCustomLabels = new HashMap<>();
        for (LabelItem item : items) {
            originalCustomLabels.put(item.fingerprint,
                    item.customLabel == null ? "" : item.customLabel);
        }

        // 设置 RecyclerView
        RecyclerView recyclerView = findViewById(R.id.recycler_labels);
        recyclerView.setLayoutManager(new LinearLayoutManager(this));
        adapter = new LabelAdapter(items);
        recyclerView.setAdapter(adapter);

        // 返回键：有未保存改动时先确认
        getOnBackPressedDispatcher().addCallback(this, new OnBackPressedCallback(true) {
            @Override
            public void handleOnBackPressed() {
                handleBackOrUp();
            }
        });

        // 复制全部
        findViewById(R.id.btn_copy_all).setOnClickListener(v -> {
            syncEditsFromAdapter();
            String text = clm.exportAllText();
            ClipboardManager clipboard = (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
            ClipData clip = ClipData.newPlainText("label_config", text);
            clipboard.setPrimaryClip(clip);
            Toast.makeText(this, R.string.label_copied, Toast.LENGTH_SHORT).show();
        });

        // 粘贴全部
        findViewById(R.id.btn_paste_all).setOnClickListener(v -> {
            ClipboardManager clipboard = (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
            if (clipboard.hasPrimaryClip() && clipboard.getPrimaryClip() != null
                    && clipboard.getPrimaryClip().getItemCount() > 0) {
                CharSequence text = clipboard.getPrimaryClip().getItemAt(0).getText();
                if (text != null) {
                    syncEditsFromAdapter();
                    // 先将当前 adapter 中的自定义标签同步到 clm
                    Map<String, String> currentMap = buildMapFromItems();
                    clm.setCustomLabelMap(currentMap);
                    int count = clm.importFromText(text.toString());
                    // 更新 items
                    Map<String, String> newMap = clm.getCustomLabelMap();
                    for (LabelItem item : items) {
                        item.customLabel = newMap.getOrDefault(item.fingerprint, "");
                    }
                    adapter.notifyDataSetChanged();
                    Toast.makeText(this, getString(R.string.label_imported, count), Toast.LENGTH_SHORT).show();
                } else {
                    Toast.makeText(this, R.string.label_clipboard_empty, Toast.LENGTH_SHORT).show();
                }
            } else {
                Toast.makeText(this, R.string.label_clipboard_empty, Toast.LENGTH_SHORT).show();
            }
        });

        // 清除全部自定义标签
        findViewById(R.id.btn_clear_all).setOnClickListener(v -> {
            for (LabelItem item : items) {
                item.customLabel = "";
            }
            adapter.notifyDataSetChanged();
            Toast.makeText(this, R.string.label_cleared, Toast.LENGTH_SHORT).show();
        });

        // 保存
        findViewById(R.id.btn_label_save).setOnClickListener(v -> {
            syncEditsFromAdapter();
            adapter.flushEdits();
            Map<String, String> map = buildMapFromItems();
            clm.setCustomLabelMap(map);
            String json = clm.toCustomLabelJson();
            sp.edit().putString("customLabels", json).apply();
            Toast.makeText(this, R.string.save_succeed, Toast.LENGTH_SHORT).show();
            finish();
        });
    }

    @Override
    public void onPause() {
        if (adapter != null) {
            adapter.flushEdits();
        }
        super.onPause();
        overridePendingTransition(0, android.R.anim.slide_out_right);
    }

    /** ActionBar 的 Up 按钮走与返回键相同的确认逻辑。 */
    @Override
    public boolean onSupportNavigateUp() {
        handleBackOrUp();
        return true;
    }

    private void handleBackOrUp() {
        if (adapter != null) {
            adapter.flushEdits();
        }
        if (!hasUnsavedChanges()) {
            finish();
            return;
        }
        new MaterialAlertDialogBuilder(this)
                .setMessage(getString(R.string.label_discard_unsaved))
                .setNegativeButton(android.R.string.cancel, null)
                .setPositiveButton(android.R.string.ok, (dialog, which) -> finish())
                .show();
    }

    /** 判断本次会话中是否有任何 customLabel 被修改。 */
    private boolean hasUnsavedChanges() {
        if (originalCustomLabels == null || items == null) {
            return false;
        }
        for (LabelItem item : items) {
            String current = item.customLabel == null ? "" : item.customLabel;
            String original = originalCustomLabels.get(item.fingerprint);
            if (original == null) {
                original = "";
            }
            if (!current.equals(original)) {
                return true;
            }
        }
        return false;
    }

    /**
     * 从 items 列表构建指纹→自定义标签的 Map
     */
    private Map<String, String> buildMapFromItems() {
        java.util.HashMap<String, String> map = new java.util.HashMap<>();
        for (LabelItem item : items) {
            if (item.customLabel != null && !item.customLabel.isEmpty()) {
                map.put(item.fingerprint, item.customLabel);
            }
        }
        return map;
    }

    /**
     * 确保 RecyclerView 中所有 EditText 的内容已同步到 items 列表。
     * 通过清除焦点来触发 OnFocusChangeListener。
     */
    private void syncEditsFromAdapter() {
        View focused = getCurrentFocus();
        if (focused != null) {
            focused.clearFocus();
        }
    }
}
