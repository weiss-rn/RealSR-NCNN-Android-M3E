package com.tumuyan.ncnn.realsr;

import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.EditText;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.recyclerview.widget.RecyclerView;

import java.util.ArrayList;
import java.util.List;

public class LabelAdapter extends RecyclerView.Adapter<LabelAdapter.ViewHolder> {

    private final List<LabelItem> items;
    /** 当前已绑定、仍可能持有未同步文本的 ViewHolder。 */
    private final List<ViewHolder> boundHolders = new ArrayList<>();

    public LabelAdapter(List<LabelItem> items) {
        this.items = items;
    }

    @NonNull
    @Override
    public ViewHolder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
        View view = LayoutInflater.from(parent.getContext())
                .inflate(R.layout.item_label_editor, parent, false);
        return new ViewHolder(view);
    }

    @Override
    public void onBindViewHolder(@NonNull ViewHolder holder, int position) {
        LabelItem item = items.get(position);
        holder.tvCommand.setText(item.command);
        holder.tvDefaultLabel.setText(item.defaultLabel);
        holder.editCustomLabel.setText(item.customLabel);
        attachFocusListener(holder);
        if (!boundHolders.contains(holder)) {
            boundHolders.add(holder);
        }
    }

    @Override
    public void onViewRecycled(@NonNull ViewHolder holder) {
        boundHolders.remove(holder);
        super.onViewRecycled(holder);
    }

    @Override
    public int getItemCount() {
        return items.size();
    }

    /** 当 EditText 内容变化时，回写到数据（失焦时触发）。 */
    private void attachFocusListener(final ViewHolder holder) {
        holder.editCustomLabel.setOnFocusChangeListener((v, hasFocus) -> {
            if (!hasFocus) {
                int pos = holder.getAdapterPosition();
                if (pos != RecyclerView.NO_POSITION) {
                    items.get(pos).customLabel = holder.editCustomLabel.getText().toString().trim();
                }
            }
        });
    }

    /**
     * 强制保存所有 EditText 的内容到数据列表。
     * 在保存操作前调用。
     */
    public void flushEdits() {
        for (ViewHolder holder : new ArrayList<>(boundHolders)) {
            if (holder == null || holder.editCustomLabel == null) {
                continue;
            }
            int pos = holder.getAdapterPosition();
            if (pos == RecyclerView.NO_POSITION || pos < 0 || pos >= items.size()) {
                continue;
            }
            // 暂时注销监听器，避免回写过程中触发失焦回调造成重入。
            holder.editCustomLabel.setOnFocusChangeListener(null);
            items.get(pos).customLabel = holder.editCustomLabel.getText().toString().trim();
            attachFocusListener(holder);
        }
    }

    static class ViewHolder extends RecyclerView.ViewHolder {
        TextView tvCommand;
        TextView tvDefaultLabel;
        EditText editCustomLabel;

        ViewHolder(View itemView) {
            super(itemView);
            tvCommand = itemView.findViewById(R.id.tv_label_command);
            tvDefaultLabel = itemView.findViewById(R.id.tv_label_default);
            editCustomLabel = itemView.findViewById(R.id.edit_label_custom);
        }
    }
}
