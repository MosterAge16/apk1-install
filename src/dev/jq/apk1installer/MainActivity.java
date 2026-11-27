package dev.jq.apk1installer;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.ActivityNotFoundException;
import android.content.DialogInterface;
import android.content.Intent;
import android.database.Cursor;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.provider.OpenableColumns;
import android.provider.Settings;
import android.text.format.Formatter;
import android.view.View;
import android.widget.Button;
import android.widget.TextView;
import android.widget.Toast;

import java.io.BufferedInputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.ArrayList;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 轻量 apk.1 安装器主界面。
 *
 * 三个入口：QQ/微信「用其他应用打开」(ACTION_VIEW)、系统分享 (ACTION_SEND)、
 * 应用内文件选择器 (ACTION_OPEN_DOCUMENT)。
 * 流程：把来源 Uri 的内容复制到私有缓存 installs/ 目录（顺带去掉文件名尾部
 * 的 ".数字" 并校验 ZIP 魔数），再经 InstallFileProvider 唤起系统安装器。
 *
 * 注：源码刻意不用 lambda —— 无 Gradle 构建下 javac 以 android.jar 为
 * bootclasspath，无法解析 LambdaMetafactory。
 */
public class MainActivity extends Activity {

    private static final int REQ_PICK = 1001;
    private static final long KEEP_MS = 60L * 60 * 1000; // 缓存副本保留 1 小时
    /** 尾部 ".1"、".12" 等 QQ/微信追加的序号 */
    private static final Pattern TRAILING_NUM = Pattern.compile("\\.[0-9]{1,3}$");
    /** 文件名中不允许出现的字符 */
    private static final Pattern BAD_CHARS = Pattern.compile("[^\\w.\\-\u4e00-\u9fa5]");

    private TextView fileText;
    private TextView statusText;
    private TextView permText;
    private Button pickButton;
    private Button installButton;

    private File pendingFile;
    private Thread copyThread;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_main);

        fileText = (TextView) findViewById(R.id.file_text);
        statusText = (TextView) findViewById(R.id.status_text);
        permText = (TextView) findViewById(R.id.perm_text);
        pickButton = (Button) findViewById(R.id.pick_button);
        installButton = (Button) findViewById(R.id.install_button);

        pickButton.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                startActivityForResult(pickIntent(), REQ_PICK);
            }
        });
        installButton.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                startInstall();
            }
        });

        cleanOldFiles();

        if (savedInstanceState != null) {
            String path = savedInstanceState.getString("pending");
            if (path != null) {
                File f = new File(path);
                if (f.isFile()) setPending(f, f.length());
            }
        }
        handleIntent(getIntent());
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        handleIntent(intent);
    }

    @Override
    protected void onResume() {
        super.onResume();
        refreshPermText();
    }

    @Override
    protected void onSaveInstanceState(Bundle outState) {
        super.onSaveInstanceState(outState);
        if (pendingFile != null) outState.putString("pending", pendingFile.getAbsolutePath());
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode == REQ_PICK && resultCode == RESULT_OK && data != null
                && data.getData() != null) {
            prepare(data.getData());
        }
    }

    // ---------- 入口分发 ----------

    private void handleIntent(Intent intent) {
        if (intent == null || intent.getAction() == null) return;
        String action = intent.getAction();
        Uri uri = null;
        if (Intent.ACTION_VIEW.equals(action)) {
            uri = intent.getData();
        } else if (Intent.ACTION_SEND.equals(action)) {
            uri = intent.getParcelableExtra(Intent.EXTRA_STREAM);
            // 个别文件管理器会以纯文本分享文件路径
            if (uri == null) {
                String t = intent.getStringExtra(Intent.EXTRA_TEXT);
                if (t != null) {
                    t = t.trim();
                    if (t.startsWith("/")) {
                        File f = new File(t);
                        if (f.isFile()) uri = Uri.fromFile(f);
                    }
                }
            }
        } else if (Intent.ACTION_SEND_MULTIPLE.equals(action)) {
            ArrayList<Uri> list = intent.getParcelableArrayListExtra(Intent.EXTRA_STREAM);
            if (list != null && !list.isEmpty()) uri = list.get(0);
        }
        if (uri != null) prepare(uri);
    }

    private Intent pickIntent() {
        Intent it = new Intent(Intent.ACTION_OPEN_DOCUMENT);
        it.setType("*/*"); // .apk.1 没有 MIME，必须选所有文件
        it.addCategory(Intent.CATEGORY_OPENABLE); // 排除不可打开的虚拟文档
        return it;
    }

    // ---------- 文件准备 ----------

    private File installDir() {
        File dir = new File(getCacheDir(), "installs");
        if (!dir.isDirectory()) dir.mkdirs();
        return dir;
    }

    /** 清理超过保留期的历史缓存副本（刚装到一半的不会被误删） */
    private void cleanOldFiles() {
        File[] files = installDir().listFiles();
        if (files == null) return;
        long now = System.currentTimeMillis();
        for (File f : files) {
            if (now - Math.max(f.lastModified(), 0) > KEEP_MS) f.delete();
        }
    }

    private void prepare(final Uri uri) {
        if (copyThread != null && copyThread.isAlive()) {
            toast("正在处理上一个文件，请稍候");
            return;
        }
        final String displayName = displayName(uri);
        final long hintTotal = contentSize(uri);
        installButton.setEnabled(false);
        setStatus("正在读取文件…");

        copyThread = new Thread(new Runnable() {
            @Override
            public void run() {
                File out = null;
                try {
                    out = new File(installDir(), sanitize(displayName));
                    long size = copyAndVerify(open(uri), out, hintTotal);
                    final File done = out;
                    final long len = size;
                    runOnUiThread(new Runnable() {
                        @Override
                        public void run() {
                            if (isFinishing() || isDestroyed()) return; // 界面已退出
                            setPending(done, len);
                            setStatus("准备完成，点「安 装」唤起系统安装器");
                        }
                    });
                } catch (Exception e) {
                    if (out != null) out.delete();
                    final String msg = "NOT_APK".equals(e.getMessage())
                            ? "这不是 APK 文件（不是有效的 ZIP/APK 格式）"
                            : "读取失败：" + e;
                    runOnUiThread(new Runnable() {
                        @Override
                        public void run() {
                            if (isFinishing() || isDestroyed()) return; // 界面已退出
                            setStatus("❌ " + msg);
                        }
                    });
                }
            }
        }, "copy");
        copyThread.start();
    }

    private InputStream open(Uri uri) throws IOException {
        if ("file".equals(uri.getScheme())) {
            return new BufferedInputStream(new FileInputStream(uri.getPath()));
        }
        InputStream in = getContentResolver().openInputStream(uri);
        if (in == null) throw new IOException("无法打开 " + uri);
        return new BufferedInputStream(in);
    }

    /** 复制到私有目录并校验 ZIP 魔数（PK），返回实际字节数 */
    private long copyAndVerify(InputStream in, final File out, long hintTotal) throws IOException {
        long total = 0;
        long lastUi = 0;
        byte[] buf = new byte[65536];
        try (OutputStream os = new FileOutputStream(out)) {
            int n;
            while ((n = in.read(buf)) > 0) {
                os.write(buf, 0, n);
                total += n;
                long now = System.currentTimeMillis();
                if (now - lastUi > 300) {
                    lastUi = now;
                    int pct = hintTotal > 0
                            ? Math.min(100, (int) (total * 100 / hintTotal)) : -1;
                    final String msg = pct >= 0
                            ? String.format(Locale.US, "正在读取… %d%%（%s）", pct,
                                    Formatter.formatShortFileSize(MainActivity.this, total))
                            : "正在读取… " + Formatter.formatShortFileSize(MainActivity.this, total);
                    runOnUiThread(new Runnable() {
                        @Override
                        public void run() {
                            if (isFinishing() || isDestroyed()) return; // 界面已退出
                            statusText.setText(msg);
                        }
                    });
                }
            }
        } finally {
            try {
                in.close();
            } catch (IOException ignored) {
            }
        }
        try (InputStream fin = new FileInputStream(out)) {
            int b1 = fin.read();
            int b2 = fin.read();
            if (b1 != 0x50 || b2 != 0x4B) throw new IOException("NOT_APK");
        }
        return total;
    }

    // ---------- 安装 ----------

    private void startInstall() {
        if (pendingFile == null || !pendingFile.isFile()) {
            toast("请先选择一个 .apk.1 文件");
            return;
        }
        if (Build.VERSION.SDK_INT >= 26 && !getPackageManager().canRequestPackageInstalls()) {
            new AlertDialog.Builder(this)
                    .setTitle("需要「安装未知应用」权限")
                    .setMessage("Android 8 及以上系统需要先允许本应用安装未知应用。\n\n" +
                            "点「去开启」跳转到设置页，打开开关后返回，再点一次「安 装」即可。")
                    .setPositiveButton("去开启", new DialogInterface.OnClickListener() {
                        @Override
                        public void onClick(DialogInterface dialog, int which) {
                            openUnknownAppSources();
                        }
                    })
                    .setNegativeButton("取消", null)
                    .show();
            return;
        }
        Uri shareUri = InstallFileProvider.uriFor(pendingFile);
        Intent it = new Intent(Intent.ACTION_VIEW);
        it.setDataAndType(shareUri, InstallFileProvider.MIME_APK);
        it.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        try {
            startActivity(it);
            setStatus("已唤起系统安装器，请按提示完成安装");
        } catch (ActivityNotFoundException e) {
            setStatus("❌ 找不到系统安装器");
        }
        refreshPermText();
    }

    private void openUnknownAppSources() {
        try {
            startActivity(new Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                    Uri.parse("package:" + getPackageName())));
        } catch (ActivityNotFoundException e) {
            try {
                startActivity(new Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES));
            } catch (Exception e2) {
                toast("无法打开设置页，请到系统设置中手动开启");
            }
        }
    }

    // ---------- UI 辅助 ----------

    private void setPending(File f, long size) {
        pendingFile = f;
        fileText.setText("📄 " + f.getName() + "\n" + Formatter.formatShortFileSize(this, size));
        installButton.setEnabled(true);
    }

    private void setStatus(final String msg) {
        runOnUiThread(new Runnable() {
            @Override
            public void run() {
                if (isFinishing() || isDestroyed()) return; // 界面已退出
                statusText.setText(msg);
            }
        });
    }

    private void refreshPermText() {
        if (Build.VERSION.SDK_INT >= 26) {
            permText.setText(getPackageManager().canRequestPackageInstalls()
                    ? "✓ 已允许安装未知应用"
                    : "⚠ 尚未允许「安装未知应用」，首次点安装时会引导开启");
        } else {
            permText.setText("✓ 可直接安装（Android 5.0～7.x）");
        }
    }

    private void toast(String msg) {
        Toast.makeText(this, msg, Toast.LENGTH_SHORT).show();
    }

    // ---------- Uri 元信息 ----------

    private String displayName(Uri uri) {
        try (Cursor c = getContentResolver().query(uri, null, null, null, null)) {
            if (c != null && c.moveToFirst()) {
                int i = c.getColumnIndex(OpenableColumns.DISPLAY_NAME);
                if (i >= 0 && !c.isNull(i)) return c.getString(i);
            }
        } catch (Exception ignored) {
        }
        String p = uri.getLastPathSegment();
        return p != null ? p : "install.apk";
    }

    private long contentSize(Uri uri) {
        try (Cursor c = getContentResolver().query(uri, null, null, null, null)) {
            if (c != null && c.moveToFirst()) {
                int i = c.getColumnIndex(OpenableColumns.SIZE);
                if (i >= 0 && !c.isNull(i)) return c.getLong(i);
            }
        } catch (Exception ignored) {
        }
        return -1;
    }

    /** 去掉尾部 ".数字"、补 .apk 后缀、替换非法字符、限制长度 */
    static String sanitize(String name) {
        if (name == null) name = "";
        int slash = Math.max(name.lastIndexOf('/'), name.lastIndexOf('\\'));
        if (slash >= 0) name = name.substring(slash + 1);
        String n = name.trim();
        while (true) {
            Matcher m = TRAILING_NUM.matcher(n);
            if (!m.find()) break;
            n = n.substring(0, m.start()); // 去掉尾部的 ".数字"
        }
        if (!n.toLowerCase(Locale.US).endsWith(".apk")) n = n + ".apk";
        n = BAD_CHARS.matcher(n).replaceAll("_");
        if (n.length() > 100) n = n.substring(0, 96) + ".apk";
        if (n.isEmpty() || n.startsWith(".")) n = "install.apk";
        return n;
    }
}
