package com.moji.notes;

import android.app.AlertDialog;
import android.content.Context;
import android.content.DialogInterface;
import android.graphics.Color;
import android.text.InputType;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

/** 插入表格：选择行数与列数的弹窗（原生控件实现） */
public class TableSizeDialog {

    public interface Callback {
        void onConfirm(int rows, int cols);
    }

    private static final int MAX_ROWS = 30;
    private static final int MAX_COLS = 12;
    private static final int MIN = 1;

    public static void show(final Context ctx, final Callback cb) {
        final float dp = ctx.getResources().getDisplayMetrics().density;

        final LinearLayout root = new LinearLayout(ctx);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding((int) (20 * dp), (int) (16 * dp), (int) (20 * dp), (int) (8 * dp));
        root.setBackgroundColor(Color.parseColor("#FFFDF9"));

        TextView hint = new TextView(ctx);
        hint.setText("选择要插入的表格大小，第一行为表头。");
        hint.setTextColor(Color.parseColor("#57534E"));
        hint.setTextSize(13);
        root.addView(hint, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        final EditText rowsInput = makeInput(ctx, 3);
        final EditText colsInput = makeInput(ctx, 3);
        final TextView preview = new TextView(ctx);

        root.addView(makeRow(ctx, "行数（不含表头）", rowsInput, dp));
        root.addView(makeRow(ctx, "列数", colsInput, dp));

        /* 预览区域 */
        final ScrollView scroll = new ScrollView(ctx);
        preview.setTextColor(Color.parseColor("#8A8580"));
        preview.setTextSize(12);
        preview.setPadding(0, (int) (6 * dp), 0, (int) (2 * dp));
        scroll.addView(preview);
        root.addView(scroll, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, (int) (84 * dp)));

        final Runnable redraw = new Runnable() {
            @Override public void run() {
                int r = clampRows(parse(rowsInput.getText().toString(), 3));
                int c = clampCols(parse(colsInput.getText().toString(), 3));
                rowsInput.setText(String.valueOf(r));
                colsInput.setText(String.valueOf(c));
                StringBuilder sb = new StringBuilder();
                sb.append("将插入 ").append(c).append(" 列 × ").append(r + 1).append(" 行（含表头）\n\n");
                for (int i = 0; i <= r; i++) {
                    for (int j = 0; j < c; j++) {
                        sb.append(i == 0 ? "■ " : "□ ");
                    }
                    sb.append('\n');
                }
                preview.setText(sb.toString());
            }
        };
        preview.setTextSize(12);
        preview.setTypeface(android.graphics.Typeface.MONOSPACE);

        /* 加上下按钮 */
        attachStepper(rowsInput, -1, MAX_ROWS, redraw, dp);
        attachStepper(colsInput, -1, MAX_COLS, redraw, dp);
        redraw.run();

        new AlertDialog.Builder(ctx)
                .setTitle("插入表格")
                .setView(root)
                .setPositiveButton("插入", new DialogInterface.OnClickListener() {
                    @Override public void onClick(DialogInterface d, int which) {
                        int r = clampRows(parse(rowsInput.getText().toString(), 3));
                        int c = clampCols(parse(colsInput.getText().toString(), 3));
                        if (cb != null) { cb.onConfirm(r, c); }
                    }
                })
                .setNegativeButton("取消", null)
                .show();
    }

    /* ---------------- 辅助 ---------------- */

    private static int parse(String s, int def) {
        try { return Integer.parseInt(s.trim()); } catch (Exception e) { return def; }
    }
    private static int clampRows(int v) { return Math.max(MIN, Math.min(MAX_ROWS, v)); }
    private static int clampCols(int v) { return Math.max(MIN, Math.min(MAX_COLS, v)); }

    private static EditText makeInput(Context ctx, int def) {
        EditText e = new EditText(ctx);
        e.setInputType(InputType.TYPE_CLASS_NUMBER);
        e.setText(String.valueOf(def));
        e.setTextColor(Color.parseColor("#1C1B19"));
        e.setTextSize(15);
        e.setGravity(Gravity.CENTER);
        e.setSelectAllOnFocus(true);
        return e;
    }

    private static LinearLayout makeRow(Context ctx, String label, final EditText input, float dp) {
        LinearLayout row = new LinearLayout(ctx);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(0, (int) (8 * dp), 0, 0);

        TextView tv = new TextView(ctx);
        tv.setText(label);
        tv.setTextColor(Color.parseColor("#57534E"));
        tv.setTextSize(13);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        row.addView(tv, lp);
        row.addView(input, new LinearLayout.LayoutParams((int) (56 * dp), ViewGroup.LayoutParams.WRAP_CONTENT));
        return row;
    }

    /** 在 input 的父布局后面追加 − / ＋ 按钮（父布局需为 LinearLayout 横向） */
    private static void attachStepper(final EditText input, final int min, final int max,
                                      final Runnable redraw, final float dp) {
        if (!(input.getParent() instanceof LinearLayout)) { return; }
        LinearLayout row = (LinearLayout) input.getParent();
        row.addView(makeStepBtn(input.getContext(), "−", -1, input, min, redraw, dp),
                new LinearLayout.LayoutParams((int) (34 * dp), (int) (34 * dp)));
        row.addView(makeStepBtn(input.getContext(), "＋", +1, input, max, redraw, dp),
                new LinearLayout.LayoutParams((int) (34 * dp), (int) (34 * dp)));
        input.addTextChangedListener(new android.text.TextWatcher() {
            private final android.os.Handler h = new android.os.Handler(android.os.Looper.getMainLooper());
            private final Runnable r = new Runnable() { @Override public void run() { redraw.run(); } };
            @Override public void beforeTextChanged(CharSequence s, int a, int b, int c) { }
            @Override public void onTextChanged(CharSequence s, int a, int b, int c) { }
            @Override public void afterTextChanged(android.text.Editable s) {
                h.removeCallbacks(r);
                h.postDelayed(r, 220);
            }
        });
    }

    private static Button makeStepBtn(Context ctx, String label, final int delta,
                                      final EditText input, final int limit,
                                      final Runnable redraw, float dp) {
        Button b = new Button(ctx);
        b.setText(label);
        b.setTextSize(16);
        b.setTextColor(Color.parseColor("#1C1B19"));
        b.setBackgroundColor(Color.parseColor("#F1EFEA"));
        b.setPadding(0, 0, 0, 0);
        b.setMinimumWidth(0);
        b.setMinimumHeight(0);
        b.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                int cur = parse(input.getText().toString(), 1);
                int next = cur + delta;
                if (next < MIN) { next = MIN; }
                if (next > limit) { next = limit; }
                input.setText(String.valueOf(next));
                input.setSelection(input.getText().length());
                redraw.run();
            }
        });
        return b;
    }
}
