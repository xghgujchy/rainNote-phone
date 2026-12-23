package com.moji.notes;

import android.app.Activity;
import android.content.Intent;
import android.graphics.Color;
import android.os.Bundle;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

/**
 * Markdown 语法提示页（手机端）
 * 从编辑页左上角「？」或工具菜单进入；点击某条可把示例插入编辑器。
 */
public class MdGuideActivity extends Activity {

    /** 条目：标题、说明、Markdown 源码 */
    private static final String[][] ITEMS = new String[][]{
            {"标题", "在文字前面加 # 号，# 越多标题越小。# 后面要有一个空格。", "# 一级标题\n## 二级标题\n### 三级标题"},
            {"加粗 / 斜体 / 删除线", "用成对的符号包住文字：** 加粗，* 斜体，~~ 删除线。", "这是 **加粗文字**，这是 *斜体文字*，这是 ~~删除线~~。"},
            {"段落与换行", "直接回车换行；想另起一段，就空一行。", "第一段文字。\n\n第二段文字。"},
            {"无序列表", "每行以 - 或 * 开头，后面加一个空格。", "- 苹果\n- 香蕉\n- 橘子"},
            {"有序列表", "每行以 数字. 开头，后面加一个空格。", "1. 打开应用\n2. 新建笔记\n3. 开始书写"},
            {"任务清单", "- [ ] 表示未完成，- [x] 表示已完成。", "- [ ] 待办事项\n- [x] 已完成事项"},
            {"引用", "在段落前加 > 号，适合摘录和强调。", "> 好的笔记是思考的痕迹。"},
            {"代码", "行内代码用一对反引号包起来；代码块用三个反引号。", "行内代码：`console.log(\"你好\")`\n\n```js\nfunction greet(name) {\n  return \"你好，\" + name;\n}\n```"},
            {"表格", "第一行是表头，第二行用 --- 分隔每一列，竖线 | 分列。", "| 名称 | 数量 | 备注 |\n| --- | --- | --- |\n| 苹果 | 3 | 新鲜 |\n| 香蕉 | 5 | 待买 |"},
            {"链接与图片", "链接写成 [文字](网址)；图片在方括号前加一个感叹号。", "[百度一下](https://www.baidu.com)\n\n![图片说明](图片地址)"},
            {"分割线", "单独一行写三个减号 ---。", "---"},
            {"数学公式", "行内公式用一对 $ 包起来，独立成行的公式用两对 $$ 包起来。", "行内公式：$E = mc^2$"}
    };

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        final float dp = getResources().getDisplayMetrics().density;

        LinearLayout page = new LinearLayout(this);
        page.setOrientation(LinearLayout.VERTICAL);
        page.setBackgroundColor(Color.parseColor("#F6F5F2"));
        page.setFitsSystemWindows(true);

        /* 顶栏 */
        LinearLayout bar = new LinearLayout(this);
        bar.setOrientation(LinearLayout.HORIZONTAL);
        bar.setGravity(Gravity.CENTER_VERTICAL);
        bar.setBackgroundColor(Color.parseColor("#FFFDF9"));
        bar.setPadding((int) (8 * dp), (int) (6 * dp), (int) (12 * dp), (int) (6 * dp));

        TextView back = new TextView(this);
        back.setText("‹ 返回");
        back.setTextSize(15);
        back.setTextColor(Color.parseColor("#1C1B19"));
        back.setPadding((int) (10 * dp), (int) (8 * dp), (int) (10 * dp), (int) (8 * dp));
        back.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { finish(); }
        });
        bar.addView(back);

        TextView title = new TextView(this);
        title.setText("Markdown 语法提示");
        title.setTextSize(16);
        title.setTextColor(Color.parseColor("#1C1B19"));
        title.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
        LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        tlp.leftMargin = (int) (6 * dp);
        bar.addView(title, tlp);
        page.addView(bar);

        /* 说明 */
        TextView intro = new TextView(this);
        intro.setText("Markdown 用符号来标记格式。下面每一条都给出写法和效果，点一条就能把示例插入到笔记里。");
        intro.setTextSize(13);
        intro.setTextColor(Color.parseColor("#57534E"));
        intro.setLineSpacing(0, 1.5f);
        intro.setBackgroundColor(Color.parseColor("#F6F3EC"));
        int pad = (int) (12 * dp);
        intro.setPadding(pad, pad, pad, pad);
        LinearLayout.LayoutParams ilp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        ilp.setMargins((int) (14 * dp), (int) (10 * dp), (int) (14 * dp), (int) (8 * dp));
        page.addView(intro, ilp);

        /* 列表 */
        ScrollView scroll = new ScrollView(this);
        LinearLayout list = new LinearLayout(this);
        list.setOrientation(LinearLayout.VERTICAL);
        list.setPadding((int) (14 * dp), (int) (4 * dp), (int) (14 * dp), (int) (20 * dp));
        scroll.addView(list);

        for (int i = 0; i < ITEMS.length; i++) {
            final int idx = i;
            LinearLayout card = new LinearLayout(this);
            card.setOrientation(LinearLayout.VERTICAL);
            card.setBackgroundColor(Color.WHITE);
            card.setPadding((int) (14 * dp), (int) (12 * dp), (int) (14 * dp), (int) (12 * dp));

            TextView name = new TextView(this);
            name.setText(ITEMS[i][0]);
            name.setTextSize(15);
            name.setTextColor(Color.parseColor("#1C1B19"));
            name.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
            card.addView(name);

            TextView desc = new TextView(this);
            desc.setText(ITEMS[i][1]);
            desc.setTextSize(12.5f);
            desc.setTextColor(Color.parseColor("#57534E"));
            desc.setLineSpacing(0, 1.45f);
            LinearLayout.LayoutParams dlp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            dlp.topMargin = (int) (4 * dp);
            card.addView(desc, dlp);

            TextView code = new TextView(this);
            code.setText(ITEMS[i][2]);
            code.setTextSize(12.5f);
            code.setTextColor(Color.parseColor("#E8E4DA"));
            code.setTypeface(android.graphics.Typeface.MONOSPACE);
            code.setBackgroundColor(Color.parseColor("#1F1E1C"));
            code.setLineSpacing(0, 1.5f);
            int cp = (int) (8 * dp);
            code.setPadding(cp, cp, cp, cp);
            LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            clp.topMargin = (int) (8 * dp);
            card.addView(code, clp);

            LinearLayout btnRow = new LinearLayout(this);
            btnRow.setOrientation(LinearLayout.HORIZONTAL);
            btnRow.setGravity(Gravity.END);
            LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            blp.topMargin = (int) (8 * dp);

            TextView insertBtn = new TextView(this);
            insertBtn.setText("插入示例");
            insertBtn.setTextSize(13);
            insertBtn.setTextColor(Color.parseColor("#F7F3EA"));
            insertBtn.setBackgroundColor(Color.parseColor("#1C1B19"));
            insertBtn.setPadding((int) (14 * dp), (int) (7 * dp), (int) (14 * dp), (int) (7 * dp));
            insertBtn.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) {
                    Intent out = new Intent();
                    out.putExtra("md", ITEMS[idx][2]);
                    setResult(RESULT_OK, out);
                    finish();
                }
            });
            btnRow.addView(insertBtn);
            card.addView(btnRow, blp);

            LinearLayout.LayoutParams cardLp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            cardLp.bottomMargin = (int) (10 * dp);
            list.addView(card, cardLp);
        }

        page.addView(scroll, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));
        setContentView(page);
    }
}
