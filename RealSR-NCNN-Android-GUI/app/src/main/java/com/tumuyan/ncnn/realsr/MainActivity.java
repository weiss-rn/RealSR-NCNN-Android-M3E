package com.tumuyan.ncnn.realsr;

import static com.tumuyan.ncnn.realsr.UriUntils.getFileName;

import androidx.annotation.NonNull;
import androidx.appcompat.app.AppCompatActivity;
import androidx.appcompat.widget.SearchView;
import androidx.core.app.ActivityCompat;
import androidx.core.app.NotificationCompat;
import androidx.core.content.ContextCompat;
import androidx.core.content.FileProvider;

import android.Manifest;
import android.app.Activity;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.content.ClipData;
import android.content.Context;
import android.content.ComponentName;
import android.content.ServiceConnection;
import android.content.Intent;
import android.app.PendingIntent;
import android.os.IBinder;
import android.content.SharedPreferences;
import android.content.pm.ActivityInfo;
import android.content.pm.PackageManager;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.icu.text.SimpleDateFormat;
import android.media.MediaScannerConnection;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Environment;
import android.util.Log;
import android.view.Menu;
import android.view.MenuItem;
import android.view.View;
import android.widget.AdapterView;
import android.widget.ArrayAdapter;
import android.widget.Spinner;
import android.widget.TextView;
import android.widget.Toast;

import com.davemorrissey.labs.subscaleview.ImageSource;
import com.davemorrissey.labs.subscaleview.SubsamplingScaleImageView;
import com.google.android.material.appbar.MaterialToolbar;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Date;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public class MainActivity extends AppCompatActivity {
    private static final int SELECT_IMAGE = 1, SELECT_MULTI_IMAGE = 2;
    private static final int MY_PERMISSIONS_REQUEST = 100;
    private static final String CMD_CP_LIB_OPENCL = " if [ -e /system/vendor/lib64/libOpenCL.so ]; then cp /system/vendor/lib64/libOpenCL.so ./; elif [ -e /system/lib64/libOpenCL.so ]; then cp /system/lib64/libOpenCL.so ./; elif  [ -e /system/vendor/lib/libOpenCL.so ]; then cp /system/vendor/lib/libOpenCL.so ./; elif [ -e /system/lib/libOpenCL.so ]; then cp /system/lib/libOpenCL.so ./; else echo \"[warning]libOpenCL.so not find\"; fi; if [ -e /system/vendor/lib/egl/libGLES_mali.so ]; then cp /system/vendor/lib/egl/libGLES_mali.so ./; elif [ -e /system/lib/egl/libGLES_mali.so ]; then cp /system/lib/egl/libGLES_mali.so ./; else echo \"[warning]libGLES_mali.so not find\"; fi";
    private static final String CMD_RESET_CACHE = CMD_CP_LIB_OPENCL
            + ";rm -f *.cache;rm -f */*.cache;chmod +x *; echo Cache has been reset.;ls";
    private int selectCommand = 0;
    private String threadCount = "";
    private SubsamplingScaleImageView imageView;
    private View previewEmpty;
    private TextView logTextView;
    private boolean initProcess;
    private final String galleryPath = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DCIM)
            + File.separator + "RealSR";
    private File outputFile, outputGif, inputFile, titleFile;

    /**
     * String dir 是应用的工作目录，用于存放临时文件和执行命令。
     * 典型值： /data/data/com.tumuyan.ncnn.realsr/cache/realsr
     * 在 onCreate() 阶段赋值，后续无法修改: dir = cache_dir + "/realsr";
     * 其他应用无法访问或修改，使用此变量不存在注入风险。
     */
    private String dir, cache_dir;
    private String modelName = "SR";
    private SearchView searchView;
    private MenuItem menuProgress;
    private Spinner spinner;
    private int format, name, name2, notify, dirOutputFormat;
    private String BUSY, ERR, DONE;
    private String outputSavePath = "";
    private String inputFileName = "";

    private String[] formats;

    private String[] command = null;
    private String log = "";
    private CommandListManager commandListManager;
    private ProgressLogHelper progressLogHelper;

    /** 图片导入状态：Run 必须等待导入完成，避免处理到缺失/半成品输入。 */
    private volatile boolean inputLoading;
    private volatile boolean inputReady;
    /** 所有 Activity 实例共享的输入所有权，避免旧实例发布覆盖新实例。 */
    private static final Object IMPORT_LOCK = new Object();
    private static long NEXT_IMPORT_BATCH_ID;
    private static volatile MainActivity ACTIVE_IMPORT_OWNER;
    /** 当前导入批次标识；旧批次的迟到 worker 不得改动新批次的就绪状态。 */
    private long importBatchId;
    /** 当前批次的暂存目录（相对 dir）；导入先写这里，整批成功后才发布到 input.png。 */
    private String importStageRel = "";
    private int expectedImports;
    private int pendingImports;
    private int failedImports;
    /** 已为本次批量导入预约的输入文件名，避免并发写入互相覆盖。 */
    private final Set<String> reservedInputNames = new HashSet<>();
    private boolean restoringSelection;
    private String selectedCommandFingerprint = "";

    /** 图片预处理 / 本地 shell 命令在此执行，避免阻塞 UI 线程导致 ANR。 */
    private final ExecutorService preprocessExecutor = Executors.newSingleThreadExecutor();

    private final String[] bench_mark_commands = new String[] {
            "./realsr-ncnn -c 46 -i img/PM5544.jpeg -o input.png  -m models-Real-ESRGAN",
            "./realsr-ncnn -c 46 -i input.png -o output.png  -m models-Real-ESRGANv3-anime -s 4"
    };
    private int tileSize;
    private boolean useCPU;
    private int mnnBackend;
    private boolean keepScreen;
    private boolean useMultFiles;
    private boolean prePng;
    private boolean preFrame;
    private boolean autoSave;
    private boolean showSearchView, showFinalCommand;
    private String savePath = galleryPath;

    private static final int NOTIFY_ID = 1;
    private static final String CHANNEL_ID_RESULT = "channel_result";

    private void sendNotification(Context mContext, String text, boolean force) {
        // New Logic: 0=Silent, 1=Result, 2=Detailed, 3=Detailed(AutoDismiss).
        // So if notify == 0 or 3, we don't show result notification.
        // But if force is true, we show it anyway (e.g. for error in AutoDismiss mode).
        if (!force && (notify == 0 || notify == 3))
            return;

        NotificationManager notificationManager = (NotificationManager) getSystemService(Context.NOTIFICATION_SERVICE);

        if (text == null) {
            notificationManager.cancel(NOTIFY_ID);
            return;
        }

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            NotificationChannel channel = new NotificationChannel(
                    CHANNEL_ID_RESULT,
                    getString(R.string.notification_channel_result),
                    NotificationManager.IMPORTANCE_HIGH);
            channel.setDescription(getString(R.string.notification_channel_result_desc));
            notificationManager.createNotificationChannel(channel);
        }

        Intent intent = new Intent(this, MainActivity.class);
        intent.setFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP);
        PendingIntent pendingIntent = PendingIntent.getActivity(this, 0, intent,
                PendingIntent.FLAG_UPDATE_CURRENT
                        | (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M ? PendingIntent.FLAG_IMMUTABLE : 0));

        NotificationCompat.Builder mBuilder = new NotificationCompat.Builder(mContext, CHANNEL_ID_RESULT);
        mBuilder.setContentTitle(getString(R.string.app_name))
                .setContentText(text)
                .setWhen(System.currentTimeMillis())
                .setSmallIcon(R.mipmap.ic_launcher)
                .setContentIntent(pendingIntent)
                .setAutoCancel(true)
                .setDefaults(Notification.DEFAULT_SOUND | Notification.DEFAULT_VIBRATE);
        Notification notification = mBuilder.build();
        notificationManager.notify(NOTIFY_ID, notification); // Use same ID as Service to update/replace it
    }

    @Override
    public boolean onCreateOptionsMenu(Menu menu) {
        getMenuInflater().inflate(R.menu.main_menu, menu);
        menuProgress = menu.findItem(R.id.progress);
        if (initProcess) {
            initProcess = false;
            menuProgress.setTitle("");
            Log.i("onCreateOptionsMenu", "onCreate() done");
        }
        return true;
    }

    @Override
    public boolean onOptionsItemSelected(@NonNull MenuItem item) {

        final String q;
        String imageName = "/output.png";
        boolean bench_mark_mode = false;
        int v = item.getItemId();
        if (v == R.id.progress) {
            stopCommand();
            return false;
        } else if (v == R.id.menu_share) {
            if (inputIsGifAnimation)
                shareImage("output.gif");
            else
                shareImage("output.png");
            return false;
        } else if (v == R.id.menu_avir2) {
            q = "./resize-ncnn -i input.png -o output.png  -m avir -s 0.5";
        } else if (v == R.id.menu_nearest4) {
            q = "./resize-ncnn -i input.png -o output.png  -m nearest -s 4";
        } else if (v == R.id.menu_de_nearest) {
            q = "./resize-ncnn -i input.png -o output.png  -m de-nearest";
        } else if (v == R.id.menu_de_nearest2) {
            q = "./resize-ncnn -i input.png -o output.png  -m de-nearest2";
        } else if (v == R.id.menu_perfectpixel){
            q = "./resize-ncnn -i input.png -o output.png  -m perfectpixel -s 0";
        } else if (v == R.id.menu_perfectpixel1){
            q = "./resize-ncnn -i input.png -o output.png  -m perfectpixel -s 1";
        } else if (v == R.id.menu_perfectpixel2) {
            q = "./resize-ncnn -i input.png -o output.png  -m perfectpixel -s 5";
        } else if (v == R.id.menu_magick2) {
            q = "./magick input.png -resize 50% output.png";
        } else if (v == R.id.menu_magick3) {
            q = "./magick input.png -resize 33.33% output.png";
        } else if (v == R.id.menu_magick4) {
            q = "./magick input.png -resize 25% output.png";
        } else if (v == R.id.menu_out2in) {
            if (inputIsGifAnimation) {
                Toast.makeText(this, R.string.not_support_animation, Toast.LENGTH_SHORT).show();
                return false;
            } else {
                q = "cp output.png input.png";
                imageName = "/input.png";
            }
        } else if (v == R.id.menu_in) {
            q = "in";
        } else if (v == R.id.menu_out) {
            q = "out";
        } else if (v == R.id.menu_help) {
            q = "help";
        } else if (v == R.id.menu_reset_cache) {
            q = CMD_RESET_CACHE;
            imageName = "";
        } else if (v == R.id.menu_bench_mark) {
            String append_param = "";
            if (tileSize > 0)
                append_param = " -t " + tileSize;
            if (useCPU)
                append_param += (" -g -1");

            append_param += ";";
            q = "rm -rf *.png; ls *.png; " + bench_mark_commands[0] + append_param + bench_mark_commands[1]
                    + append_param;

            imageName = "/img/realsr.png";
            bench_mark_mode = true;
            setPreviewVisible(false);
            if (keepScreen) {
                logTextView.setKeepScreenOn(true);
            }
        } else if (v == R.id.menu_dir_batch) {
            // 先结束主界面任务，确保收到 onCancelled 并清掉 Busy/常亮状态；
            // 否则批处理静默替换任务后，主界面会残留旧的运行状态。
            stopCommand();
            Intent intent = new Intent(this, DirectoryProcessActivity.class);
            startActivity(intent);
            return true;
        } else
            q = "";

        if (blockIfInputNotReady(q))
            return false;

        if (!run_fake_command(q)) {
            stopCommand();
            String finalImageName = imageName;
            boolean final_bench_mark_mode = bench_mark_mode;
            new Thread(() -> {
                if (q.equals(CMD_RESET_CACHE)) {
                    AssetsCopyer.releaseAssets(this, "realsr", cache_dir, false);
                }

                run20(q, final_bench_mark_mode, false);
                final File finalfile = new File(dir + finalImageName);
                if (finalfile.exists() && (!finalfile.isDirectory())) {
                    runOnUiThread(() -> {
                        setPreviewVisible(true);
                        imageView.setImage(ImageSource.uri(finalfile.getAbsolutePath()));
                        logTextView.setKeepScreenOn(false);
                    });
                } else {
                    runOnUiThread(() -> setPreviewVisible(false));
                }
            }).start();
        }

        return super.onOptionsItemSelected(item);
    }

    // 删除文件或者目录
    public static void deleteFile(File f) {
        if (f.isDirectory()) {
            // 获取目录下所有文件和目录
            File[] files = f.listFiles();
            if (files != null) {
                for (File file : files) {
                    if (file.isDirectory()) {
                        deleteFile(file);
                    } else {
                        file.delete();
                    }
                }
            }
        }
        f.delete();
    }

    /** 把任意位置的已保存输出复制到缓存目录，供 FileProvider 安全分享。 */
    private File prepareShareFile(String path) {
        File original = new File(dir, path);
        if (!outputSavePath.isEmpty()) {
            File saved = new File(outputSavePath);
            if (saved.isFile()) original = saved;
        }
        if (!original.isFile()) return null;

        File copy = new File(dir, "share_output_" + original.getName());
        try (InputStream in = new FileInputStream(original);
             OutputStream out = new FileOutputStream(copy)) {
            byte[] buffer = new byte[8192];
            int read;
            while ((read = in.read(buffer)) > 0) {
                out.write(buffer, 0, read);
            }
            return copy;
        } catch (IOException e) {
            Log.e("shareImage()", "failed to copy output for sharing", e);
            return null;
        }
    }

    public void shareImage(String path) {
        Intent share_intent = new Intent();

        Uri contentUri = null;
        File file = null;
        if (!outputSavePath.isEmpty()) {
            file = new File(outputSavePath);
            if (file.isFile()) {
                try {
                    contentUri = FileProvider.getUriForFile(this,
                            BuildConfig.APPLICATION_ID + ".fileprovider",
                            file);
                } catch (IllegalArgumentException e) {
                    // 用户自定义的保存目录可能不在 file_paths.xml 声明的范围内，
                    // 回退到缓存目录中的副本，避免分享时崩溃。
                    Log.w("shareImage()", "output path is outside configured FileProvider roots", e);
                    contentUri = null;
                }
            }
        }

        if (contentUri == null) {
            file = prepareShareFile(path);
            if (file != null) {
                try {
                    contentUri = FileProvider.getUriForFile(this,
                            BuildConfig.APPLICATION_ID + ".fileprovider",
                            file);
                } catch (IllegalArgumentException e) {
                    Log.e("shareImage()", "cannot share cached copy", e);
                }
            }
        }

        if (contentUri != null) {
            String suffix = file.getName().replaceFirst(".+\\.([^.]+)$", "$1").toLowerCase(Locale.ROOT);
            switch (suffix) {
                case "png":
                    share_intent.setType("image/png");
                    break;
                case "jpg":
                case "jpeg":
                    share_intent.setType("image/jpeg");
                    break;
                case "webp":
                    share_intent.setType("image/webp");
                    break;
                case "heif":
                    share_intent.setType("image/heif");
                    break;
                case "gif":
                    share_intent.setType("image/gif");
                    break;
                default:
                    share_intent.setType("image/*");
                    break;
            }

            share_intent.setAction(Intent.ACTION_SEND);// 设置分享行为
            share_intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_GRANT_WRITE_URI_PERMISSION);
            share_intent.putExtra(Intent.EXTRA_STREAM, contentUri);
            Log.i("shareImage()", "uri = " + contentUri);
            startActivity(Intent.createChooser(share_intent, getString(R.string.share_chooser_title)));

        } else {
            Toast.makeText(getApplicationContext(), R.string.output_not_exits, Toast.LENGTH_SHORT).show();
        }
    }

    @Override
    public boolean onPrepareOptionsMenu(Menu menu) {
        return super.onPrepareOptionsMenu(menu);
    }

    @Override
    public void onResume() {
        super.onResume();

        formats = getResources().getStringArray(R.array.format);
        BUSY = getResources().getString(R.string.busy);
        ERR = getString(R.string.notification_fail);
        DONE = getString(R.string.done);

        SharedPreferences mySharePerferences = getSharedPreferences("config", Activity.MODE_PRIVATE);
        tileSize = mySharePerferences.getInt("tileSize", 0);
        threadCount = mySharePerferences.getString("threadCount", "");
        keepScreen = mySharePerferences.getBoolean("keepScreen", false);

        useMultFiles = mySharePerferences.getBoolean("useMultFiles", false);
        prePng = mySharePerferences.getBoolean("PrePng", true);
        preFrame = mySharePerferences.getBoolean("PreFrame", true);
        useCPU = mySharePerferences.getBoolean("useCPU", false);
        mnnBackend = mySharePerferences.getInt("mnnBackend", 3);
        autoSave = mySharePerferences.getBoolean("autoSave", false);
        showSearchView = mySharePerferences.getBoolean("showSearchView", false);
        if (showSearchView)
            searchView.setVisibility(View.VISIBLE);
        else
            searchView.setVisibility(View.GONE);

        showFinalCommand = mySharePerferences.getBoolean("showFinalCommand", false) && showSearchView;

        notify = mySharePerferences.getInt("notify", 0);

        format = mySharePerferences.getInt("format", 0);
        dirOutputFormat = mySharePerferences.getInt("dirOutputFormat", 0);
        name = mySharePerferences.getInt("name", 0);
        name2 = mySharePerferences.getInt("name2", 0);

        // 构建命令列表（使用 CommandListManager）
        String[] presetLabels = getResources().getStringArray(R.array.style_array);
        boolean useCustomLabel = mySharePerferences.getBoolean("useCustomLabel", false);
        commandListManager = new CommandListManager(presetLabels,
                mySharePerferences.getString("extraPath", "").trim(),
                mySharePerferences.getString("extraCommand", "").trim(),
                mySharePerferences.getString("classicalFilters", getString(R.string.default_classical_filters))
                        .split("\\s+"),
                mySharePerferences.getString("magickFilters", getString(R.string.default_magick_filters))
                        .split("\\s+"));
        commandListManager.loadCustomLabels(mySharePerferences.getString("customLabels", ""));

        Set<String> hiddenPrograms = mySharePerferences.getStringSet("hiddenPrograms", new HashSet<String>());
        command = commandListManager.getFilteredCommands(hiddenPrograms);
        String[] displayLabels = commandListManager.getFilteredLabels(hiddenPrograms, useCustomLabel);

        ArrayAdapter<String> adapter = new ArrayAdapter<>(this, R.layout.item_spinner, displayLabels);
        adapter.setDropDownViewResource(R.layout.item_spinner_dropdown);
        spinner.setAdapter(adapter);

        // 保存的是命令指纹而不是过滤后列表的下标：程序被隐藏/新增后，
        // 同一个下标可能指向完全不同的模型。
        selectedCommandFingerprint = mySharePerferences.getString("selectCommandFingerprint", "");
        int restored = -1;
        if (!selectedCommandFingerprint.isEmpty()) {
            for (int i = 0; i < command.length; i++) {
                if (selectedCommandFingerprint.equals(CommandListManager.commandFingerprint(command[i]))) {
                    restored = i;
                    break;
                }
            }
        }
        if (restored >= 0) {
            selectCommand = restored;
        } else {
            int persistedIndex = mySharePerferences.getInt("selectCommand", 2);
            selectCommand = (persistedIndex >= 0 && persistedIndex < command.length)
                    ? persistedIndex : Math.max(0, command.length - 1);
        }
        restoringSelection = true;
        if (command.length > 0)
            spinner.setSelection(selectCommand);
        restoringSelection = false;

        savePath = mySharePerferences.getString("savePath", "");
        if (savePath.isEmpty())
            savePath = galleryPath;
        try {
            File file = new File(savePath);
            if (file.isFile())
                file.delete();
            if (!file.exists())
                file.mkdirs();
        } catch (Exception e) {
            e.printStackTrace();
        }
    }

    public void readFileFromShare() {
        Intent intent = getIntent();
        String action = intent.getAction();

        if (Intent.ACTION_SEND.equals(action)) {
            beginImportBatch(1);
            Uri uri = intent.getParcelableExtra(Intent.EXTRA_STREAM);
            inputFileName = getFileName(uri, this);
            assert inputFileName != null;
            inputFileName = inputFileName.replaceFirst("\\.[^.]+$", "");
            Log.i("input file name", inputFileName);
            whiteFileFromUri(uri, "");

        } else if (Intent.ACTION_SEND_MULTIPLE.equals(action)) {
            ArrayList<Uri> imageUris = intent.getParcelableArrayListExtra(Intent.EXTRA_STREAM);
            handleSelectedImages(imageUris);

        }
    }

    /** 开始一批导入：只有整批全部成功且输出存在时才对外发布就绪状态。 */
    private synchronized void beginImportBatch(int expected) {
        synchronized (IMPORT_LOCK) {
            importBatchId = Math.max(importBatchId + 1, NEXT_IMPORT_BATCH_ID + 1);
            NEXT_IMPORT_BATCH_ID = importBatchId;
            ACTIVE_IMPORT_OWNER = this;
        }
        importStageRel = "import_stage_" + importBatchId;
        expectedImports = Math.max(0, expected);
        pendingImports = expectedImports;
        failedImports = 0;
        inputLoading = expectedImports > 0;
        inputReady = false;
        cleanupOldStages(importBatchId);
    }

    private synchronized long currentImportBatch() {
        return importBatchId;
    }

    private synchronized String currentImportStage() {
        return importStageRel;
    }

    private synchronized boolean isCurrentImportBatch(long batchId) {
        return ACTIVE_IMPORT_OWNER == this && batchId == importBatchId && batchId == NEXT_IMPORT_BATCH_ID;
    }

    /** 旧 Activity 销毁后，允许已排队导入完成，但旧实例不得再发布或写 UI。 */
    @Override
    protected void onDestroy() {
        synchronized (IMPORT_LOCK) {
            if (ACTIVE_IMPORT_OWNER == this && pendingImports > 0) {
                importStageRel = "";
                ACTIVE_IMPORT_OWNER = null;
            }
        }
        super.onDestroy();
        if (isBound) {
            unbindService(connection);
            isBound = false;
        }
        preprocessExecutor.shutdown();
    }

    private synchronized void onImportFinished(long batchId, boolean ok) {
        synchronized (IMPORT_LOCK) {
            if (!isCurrentImportBatch(batchId) || pendingImports <= 0) {
                return; // 旧批次或被另一个 Activity 接管的批次一律忽略
            }
            pendingImports--;
            if (!ok) failedImports++;
            if (pendingImports > 0) return;
            inputLoading = false;
            boolean allOk = failedImports == 0 && expectedImports > 0;
            if (allOk) {
                allOk = publishImportStage(importStageRel);
            } else {
                cleanupStage(importStageRel);
            }
            inputReady = allOk && inputFile.exists();
            inputIsGifAnimation = inputReady && inputFile.isDirectory() && hasGifFrames(dir);
            inputGifDelay = inputIsGifAnimation
                    ? Math.max(1, get_gif_frame_delay(inputFile.getPath() + "/0001.png")) : 0;
        }
    }

    /** Main 线程上的同步失败：计入当前批次。 */
    private void onCurrentImportFinished(boolean ok) {
        onImportFinished(currentImportBatch(), ok);
    }

    /** 统一在后台执行导入；成功/失败计入提交时所属的批次，文件写入该批次的暂存目录。 */
    private void saveInputImageAsync(InputStream in, String path) {
        final long batchId = currentImportBatch();
        final String stageRel = currentImportStage();
        preprocessExecutor.execute(() -> {
            boolean ok = false;
            try {
                ok = saveInputImage(in, path, batchId, stageRel);
            } finally {
                onImportFinished(batchId, ok);
            }
        });
    }

    private boolean whiteFileFromUri(Uri uri, String path) {
        if (uri != null) {
            try {
                InputStream in = getContentResolver().openInputStream(uri);
                if (null != in) {
                    saveInputImageAsync(in, path);
                } else {
                    onCurrentImportFinished(false);
                    Toast.makeText(this, R.string.share_is_null, Toast.LENGTH_SHORT).show();
                }
                return true;
            } catch (IOException e) {
                e.printStackTrace();
                onCurrentImportFinished(false);
            }
        }
        return false;
    }

    private ProcessingService processingService;
    private boolean isBound = false;

    private ServiceConnection connection = new ServiceConnection() {
        @Override
        public void onServiceConnected(ComponentName className, IBinder service) {
            ProcessingService.LocalBinder binder = (ProcessingService.LocalBinder) service;
            processingService = binder.getService();
            isBound = true;
        }

        @Override
        public void onServiceDisconnected(ComponentName arg0) {
            isBound = false;
        }
    };

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_main);

        MaterialToolbar toolbar = findViewById(R.id.toolbar);
        setSupportActionBar(toolbar);
        if (getSupportActionBar() != null) {
            getSupportActionBar().setSubtitle(R.string.main_subtitle);
        }

        if (BuildConfig.DEBUG) {
            setTitle(getString(R.string.app_name) + " (Debug)");
        }

        Intent serviceIntent = new Intent(this, ProcessingService.class);
        bindService(serviceIntent, connection, Context.BIND_AUTO_CREATE);

        imageView = findViewById(R.id.photo_view);
        previewEmpty = findViewById(R.id.preview_empty);
        View previewCard = findViewById(R.id.preview_card);
        if (previewCard != null) {
            // 28dp 大圆角需要裁切预览图；XML 的 clipToOutline 属性在较低版本上不生效。
            previewCard.setClipToOutline(true);
        }
        logTextView = findViewById(R.id.tv_log);
        searchView = findViewById(R.id.serarch_view);

        SharedPreferences mySharePerferences = getSharedPreferences("config", Activity.MODE_PRIVATE);
        prePng = mySharePerferences.getBoolean("PrePng", true);
        preFrame = mySharePerferences.getBoolean("PreFrame", true);

        int version = mySharePerferences.getInt("version", 0);
        String defaultCommand = mySharePerferences.getString("defaultCommand", "");
        searchView.setQuery(defaultCommand, false);

        cache_dir = this.getCacheDir().getAbsolutePath();
        AssetsCopyer.releaseAssets(this, "realsr", cache_dir, version == BuildConfig.VERSION_CODE);

        SharedPreferences.Editor editor = mySharePerferences.edit();
        editor.putInt("version", BuildConfig.VERSION_CODE);
        editor.apply();

        int orientation = mySharePerferences.getInt("ORIENTATION", 0);
        if (orientation == 1) {
            setRequestedOrientation(ActivityInfo.SCREEN_ORIENTATION_SENSOR);
        } else if (orientation == 2)
            setRequestedOrientation(ActivityInfo.SCREEN_ORIENTATION_PORTRAIT);
        else if (orientation == 3) {
            setRequestedOrientation(ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE);
        }

        dir = cache_dir + "/realsr";

        outputFile = new File(dir, "output.png");
        outputGif = new File(dir, "output.gif");
        inputFile = new File(dir, "input.png");
        // Activity 重建后缓存里的输入通常仍在，恢复就绪状态，避免 Run 一直被阻塞。
        inputLoading = false;
        inputReady = inputFile.exists();
        synchronized (IMPORT_LOCK) {
            // 缓存仍是唯一一份输入时仅由当前实例接管；若另一个实例正在导入，保持未就绪。
            if (inputReady && ACTIVE_IMPORT_OWNER == null) ACTIVE_IMPORT_OWNER = this;
            if (ACTIVE_IMPORT_OWNER != null && ACTIVE_IMPORT_OWNER != this) inputReady = false;
        }
        inputIsGifAnimation = inputReady && inputFile.isDirectory() && hasGifFrames(dir);
        inputGifDelay = inputIsGifAnimation
                ? Math.max(1, get_gif_frame_delay(dir + "/input.png/0001.png")) : 0;
        titleFile = new File(dir, "img/realsr.png");
        showImage(titleFile, getString(R.string.default_log));

        // 这些 chmod / cp 命令会等待子进程结束，放到后台线程执行，避免启动阶段阻塞 UI。
        preprocessExecutor.execute(() -> {
            if (version != BuildConfig.VERSION_CODE) {
                // dir 来自应用缓存目录，参数来源可信
                run_command("cd " + dir + ";" + CMD_CP_LIB_OPENCL + " chmod +x *");
            } else {
                run_command("chmod +x " + dir + " -R");
            }
        });

        spinner = findViewById(R.id.spinner);
        spinner.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener() {
            @Override
            public void onItemSelected(AdapterView<?> parent, View view, int pos, long id) {
                selectCommand = pos;
                if (!restoringSelection && command != null && pos >= 0 && pos < command.length) {
                    selectedCommandFingerprint = CommandListManager.commandFingerprint(command[pos]);
                    getSharedPreferences("config", Activity.MODE_PRIVATE).edit()
                            .putString("selectCommandFingerprint", selectedCommandFingerprint)
                            .putInt("selectCommand", pos)
                            .apply();
                }
                Log.i("setOnItemSelectedListener", "select " + pos);
            }

            @Override
            public void onNothingSelected(AdapterView<?> parent) {
            }
        });

        selectCommand = mySharePerferences.getInt("selectCommand", 2);

        searchView.setOnQueryTextListener(new SearchView.OnQueryTextListener() {
            @Override
            public boolean onQueryTextSubmit(String query) {

                String q = searchView.getQuery().toString().trim();

                if (blockIfInputNotReady(q))
                    return false;

                if (!run_fake_command(q)) {
                    stopCommand();
                    // 使用 ImageProcessor 执行
                    run20(query, false, true);
                }
                return false;
            }

            // 用户输入字符时激发该方法
            @Override
            public boolean onQueryTextChange(String newText) {
                if (newText.trim().length() < 2) {
                    if (menuProgress != null)
                        menuProgress.setTitle("");
                    return true;
                }
                if (imageView.getVisibility() == View.VISIBLE)
                    setPreviewVisible(false);
                return true;
            }
        });
        findViewById(R.id.btn_open).setOnClickListener(view -> {
            if (useMultFiles) {
                Intent intent = new Intent(Intent.ACTION_GET_CONTENT);
                intent.setType("image/*");
                intent.putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true);
                startActivityForResult(intent, SELECT_MULTI_IMAGE);

            } else {

                Intent i = new Intent(Intent.ACTION_PICK);
                i.setType("image/*");
                startActivityForResult(i, SELECT_IMAGE);
            }
        });

        findViewById(R.id.btn_save).setOnClickListener(view -> {
            File f = inputIsGifAnimation ? outputGif : outputFile;

            if (!f.exists()) {
                Toast.makeText(this, R.string.output_not_exits, Toast.LENGTH_SHORT).show();
                return;
            } else if (f.isDirectory()) {
                File[] files = f.listFiles();
                if (files == null || files.length == 0) {
                    Toast.makeText(this, R.string.output_not_exits, Toast.LENGTH_SHORT).show();
                } else {
                    Toast.makeText(this, R.string.output_is_dir, Toast.LENGTH_SHORT).show();
                }
                return;
            }
            String exportCmd = saveOutputCmd();
            preprocessExecutor.execute(() -> {
                run_command(exportCmd);
                runOnUiThread(this::checkSaveOutput);
            });
        });

        findViewById(R.id.btn_run).setOnClickListener(view -> {
            menuProgress.setTitle("");
            {
                stopCommand();
                log = "";
                StringBuffer cmd;

                if (selectCommand >= command.length) {

                    cmd = new StringBuffer(spinner.getSelectedItem().toString());
                    Log.w("btn_run.onClick", "select=" + selectCommand + ", length=" + command.length + " text=" + cmd);

                    if (run_fake_command(cmd.toString()))
                        return;
                } else {
                    final String cmd_head = command[selectCommand];
                    cmd = new StringBuffer(cmd_head);
                    if (cmd_head.matches("./(realsr|srmd|waifu2x|realcugan|mnnsr)-ncnn.+")) {
                        if (tileSize > 0 && !cmd_head.contains(" -t "))
                            cmd.append(" -t ").append(tileSize);
                        if (!threadCount.isEmpty() && !cmd_head.contains(" -j "))
                            cmd.append(" -j ").append(threadCount);
                        if (useCPU && !cmd_head.startsWith("./srmd") && !cmd_head.startsWith("./mnnsr")
                                && !cmd_head.contains(" -g "))
                            cmd.append(" -g -1");
                        if (cmd_head.startsWith("./mnnsr") && !cmd_head.contains(" -b ")) {
                            cmd.append(" -b ").append(mnnBackend);
                        }
                    }
                }

                if (blockIfInputNotReady(cmd.toString()))
                    return;

                deleteFile(outputFile);
                if (inputIsGifAnimation) {
                    outputGif.delete();
                    outputFile.mkdir();
                }
                if (keepScreen) {
                    logTextView.setKeepScreenOn(true);
                }

                if (showFinalCommand) {
                    searchView.setQuery(cmd.toString(), false);
                    Toast.makeText(this, cmd.toString(), Toast.LENGTH_SHORT).show();
                }

                run20(cmd.toString(), false, true);
            }
        });

        findViewById(R.id.btn_setting).setOnClickListener(view -> {
            Intent intent = new Intent(this, SettingActivity.class);
            this.startActivity(intent);
            overridePendingTransition(0, android.R.anim.slide_out_right);
        });

        requirePremision();

        if (menuProgress != null)
            menuProgress.setTitle("");
        else
            initProcess = true;

        readFileFromShare();
    }

    private void requirePremision() {
        if (ContextCompat.checkSelfPermission(this,
                Manifest.permission.WRITE_EXTERNAL_STORAGE) != PackageManager.PERMISSION_GRANTED) {
            ActivityCompat.requestPermissions(this,
                    new String[] { Manifest.permission.WRITE_EXTERNAL_STORAGE },
                    MY_PERMISSIONS_REQUEST);

        } else {
            // 权限已经被授予，在这里直接写要执行的相应方法即可
            File file = new File(savePath);
            if (file.isFile())
                file.delete();
            if (!file.exists())
                file.mkdirs();
        }
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, @NonNull String[] permissions,
            @NonNull int[] grantResults) {
        if (requestCode == MY_PERMISSIONS_REQUEST) {
            if (grantResults[0] != PackageManager.PERMISSION_GRANTED) {
                Toast.makeText(MainActivity.this, R.string.permission_denied, Toast.LENGTH_SHORT).show();
            }
        }
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
    }

    // 处理选中的多个文件
    private void handleSelectedImages(List<Uri> uris) {
        if (uris == null || uris.isEmpty())
            return;
        reservedInputNames.clear();
        beginImportBatch(uris.size());
        if (uris.size() == 1) {
            Uri url = uris.get(0);
            {

                inputFileName = getFileName(url, this).replaceFirst("\\.[^.]+$", "");
                Log.i("input file name", inputFileName);
                InputStream in;

                try {
                    in = getContentResolver().openInputStream(url);
                    if (null != in) {
                        saveInputImageAsync(in, "");
                    } else {
                        onCurrentImportFinished(false);
                        Toast.makeText(this, R.string.input_null, Toast.LENGTH_SHORT).show();
                    }
                } catch (Exception e) {
                    e.printStackTrace();
                    onCurrentImportFinished(false);
                    return;
                }
            }
            return;
        }

        outputFile.delete();

        final String stageRel = currentImportStage();
        SimpleDateFormat f = new SimpleDateFormat("MMdd_HHmmss");
        String time = f.format(new Date());
        for (int i = 0; i < uris.size(); i++) {
            Uri uri = uris.get(i);
            inputFileName = getFileName(uri, this).replaceFirst("\\.[^.]+$", "");
            switch (name2) {
                case 0:
                    inputFileName = String.format("%s_%s", inputFileName, time);
                    break;
                case 1:
                    inputFileName = String.format("%s_%d", inputFileName, i);
                    break;
                case 2:
                    inputFileName = String.format("%s_%d", time, i);
                    break;
                case 3:
                    inputFileName = time + "_" + inputFileName;
                    break;
            }
            // 复制是在后台排队执行的，仅检查文件是否存在不足以防冲突：
            // 必须在入队时就把文件名预约下来，否则两个同名文件会互相覆盖。
            String baseName = inputFileName;
            String candidate = baseName;
            File target;
            int j = 0;
            while (true) {
                target = new File(dir, stageRel + "/input.png/" + candidate + ".png");
                if (!reservedInputNames.contains(candidate) && !target.exists()) {
                    reservedInputNames.add(candidate);
                    break;
                }
                j++;
                candidate = baseName + "_" + j;
            }
            whiteFileFromUri(uri, target.getAbsolutePath());
        }
        // 写入发生在后台，这里显示本批次预期数量而不是尚未发布的暂存目录内容。
        logTextView.setText(String.format(getString(R.string.input_file_size), uris.size()));
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {

        if (resultCode == RESULT_OK && null != data) {
            Uri url = data.getData();

            if (requestCode == SELECT_IMAGE && null != url) {
                beginImportBatch(1);
                inputFileName = getFileName(url, this).replaceFirst("\\.[^.]+$", "");
                Log.i("input file name", inputFileName);
                InputStream in;

                try {
                    in = getContentResolver().openInputStream(url);
                    if (null != in) {
                        saveInputImageAsync(in, "");
                    } else {
                        onCurrentImportFinished(false);
                        Toast.makeText(this, R.string.input_null, Toast.LENGTH_SHORT).show();
                    }
                } catch (Exception e) {
                    e.printStackTrace();
                    onCurrentImportFinished(false);
                    return;
                }
            } else if (requestCode == SELECT_MULTI_IMAGE) {
                List<Uri> imageUris = new ArrayList<>();
                ClipData clipData = data.getClipData();
                if (clipData != null) {
                    for (int i = 0; i < clipData.getItemCount(); i++) {
                        imageUris.add(clipData.getItemAt(i).getUri());
                    }
                } else if (url != null) {
                    // 某些文件管理器即使只选了一张图也只返回 getData()。
                    imageUris.add(url);
                }
                handleSelectedImages(imageUris);
            }

        }
        super.onActivityResult(requestCode, resultCode, data);
    }

    // 在主进程执行命令但是不刷新UI，也不被打断
    public int get_gif_frame_delay(@NonNull String path) {

        StringBuilder con = new StringBuilder();
        String result;

        try {
            ProcessBuilder processBuilder = new ProcessBuilder("sh");
            processBuilder.redirectErrorStream(true);
            Process process = processBuilder.start();

            OutputStream os = process.getOutputStream();
            // dir 来自应用缓存目录，参数来源可信；path 为用户文件需转义
            String cmd = "cd " + dir + "; export LD_LIBRARY_PATH=" + dir
                    + "; ./magick identify -format \"%T \" " + ShellUtils.escapeShellArgument(path) + " ";
            os.write((cmd + "\n").getBytes(StandardCharsets.UTF_8));
            os.write("exit\n".getBytes(StandardCharsets.UTF_8));
            os.flush();
            os.close();

            BufferedReader br = new BufferedReader(new InputStreamReader(process.getInputStream(), StandardCharsets.UTF_8));
            while ((result = br.readLine()) != null) {
                con.append(result);
                con.append('\n');
            }
            if (process.waitFor() != 0) {
                Log.w("get_gif_frame_delay()", "magick failed; result=" + con);
                return -1;
            }

        } catch (Exception e) {
            e.printStackTrace();
            Log.d("get_gif_frame_delay()", "crash; result=" + con);
            return -1;
        }

        // 诊断信息可能与数值一起输出到 stdout，必须逐项校验，不能让非数字导致崩溃。
        List<Integer> delays = new ArrayList<>();
        for (String token : con.toString().trim().split("\\s+")) {
            if (token.isEmpty()) continue;
            try {
                delays.add(Integer.valueOf(token));
            } catch (NumberFormatException ignored) {
                // 忽略 magick / shell 混入的警告文本
            }
        }
        if (delays.size() < 2)
            return 0;

        long sum = 0;
        for (int delay : delays) sum += delay;
        int avg = (int) (sum / delays.size());

        Log.d("get_gif_frame_delay()", "finish; result=" + con);
        return avg;
    }

    // 在主进程执行命令但是不刷新UI，也不被打断
    public boolean run_command(@NonNull String command) {

        if (command.trim().length() < 1) {
            Log.d("run_command", "command=" + command + "; break");
            return false;
        }

        StringBuilder con = new StringBuilder();
        String result;

        try {
            ProcessBuilder processBuilder = new ProcessBuilder("sh");
            processBuilder.redirectErrorStream(true);

            Process process = processBuilder.start();

            OutputStream os = process.getOutputStream();
            if (command.startsWith("./magick")) {
                // dir 来自应用缓存目录，参数来源可信
                String magickCmd = "cd " + dir + "; export LD_LIBRARY_PATH=" + dir + "; " + command;
                os.write((magickCmd + "\n").getBytes(StandardCharsets.UTF_8));
            } else {
                os.write((command + "\n").getBytes(StandardCharsets.UTF_8));
            }
            os.write("exit\n".getBytes(StandardCharsets.UTF_8));
            os.flush();
            os.close();

            BufferedReader br = new BufferedReader(new InputStreamReader(process.getInputStream(), StandardCharsets.UTF_8));
            while ((result = br.readLine()) != null) {
                con.append(result);
                con.append('\n');
            }

            int exitCode = process.waitFor();
            Log.d("run_command", "command=" + command + "; exit=" + exitCode + "; result=" + con);
            // 必须返回真实退出码：否则 run_command("false") 也会报成功，导致转换失败
            // 仍对外发布就绪状态（缺失输出或空 GIF 帧目录）。
            return exitCode == 0;

        } catch (Exception e) {
            e.printStackTrace();
            Log.d("run_command", "command=" + command + "; crash; result=" + con);
            return false;
        }
    }

    private String progressText = "";

    // 主要的运行命令的方式
    public synchronized boolean run20(@NonNull String cmd, boolean bench_mark_mode, boolean sr) {
        Log.i("run20", "cmd = " + cmd);
        final long timeStart = System.currentTimeMillis();
        boolean export_dir = false;

        String finalCmd = cmd;
        // 用解析后的参数值判断，支持 -i "input.png" -o "output.png" 等带引号写法；
        // 原始前缀匹配（如 "./magick input"）在输入被加引号时会失配。
        final List<String> parsedArgs = ShellUtils.getArgumentValues(cmd);
        if (cmd.startsWith("./realsr-ncnn")
                || cmd.startsWith("./mnnsr-ncnn")
                || cmd.startsWith("./srmd-ncnn")
                || cmd.startsWith("./realcugan-ncnn")
                || cmd.startsWith("./resize-ncnn")
                || cmd.startsWith("./waifu2x-ncnn")
                || (cmd.startsWith("./magick") && parsedArgs.contains("input.png"))
                || cmd.startsWith("./Anime4k")) {
            if (parsedArgs.contains("input.png") && parsedArgs.contains("output.png")) {
                if (inputFile.isDirectory() && !inputIsGifAnimation) {
                    export_dir = true;
                    String safeSavePath = ShellUtils.escapeShellArgument(savePath);
                    finalCmd = ShellUtils.replaceArgumentValue(cmd, "output.png", safeSavePath);
                    String[] dirFormats = getResources().getStringArray(R.array.dir_output_format);
                    if (dirOutputFormat > 0 && dirOutputFormat < dirFormats.length) {
                        if (!finalCmd.contains(" -f ") && finalCmd.matches("./(realsr|srmd|waifu2x|realcugan|mnnsr)-ncnn.*")) {
                            finalCmd += " -f " + dirFormats[dirOutputFormat];
                        } else if (!finalCmd.contains(" -E ") && finalCmd.startsWith("./Anime4k")) {
                            finalCmd += " -E ." + dirFormats[dirOutputFormat];
                        }
                    }
                }

                if ((cmd.startsWith("./magick") || cmd.startsWith("./resize-ncnn"))
                        && parsedArgs.contains("input.png")) {
                    Log.i("run20", "deleteFile " + outputFile);
                    deleteFile(outputFile);
                }
            }

            runOnUiThread(() -> {
                menuProgress.setTitle(BUSY);
                sendNotification(this, BUSY, false);
            });
            modelName = "Real-ESRGAN-anime";
            if (cmd.matches(".+\\s-m(\\s+)\\S*models-.+")) {
                modelName = cmd.replaceFirst(".+\\s-m(\\s+)\\S*models-(\\S+).*", "$2");
            }
            if (cmd.startsWith("./Anime4k")) {
                modelName = "Anime4k";
                if (cmd.contains("-w"))
                    modelName += "-ACNet";
                if (cmd.contains("-H"))
                    modelName += "-HDN";
            } else if (modelName.matches("(se|nose|pro)")) {
                modelName = "Real-CUGAN-" + modelName;
            } else if (cmd.startsWith("./realcugan-ncnn")) {
                modelName = "Real-CUGAN";
                if (cmd.contains(" -c "))
                    modelName += cmd.replaceFirst(".+\\s-c(\\s+)(\\S+)\\s.*", "-C$2");
                if (cmd.contains(" -n "))
                    modelName += cmd.replaceFirst(".+\\s-n(\\s+)(\\S+)\\s.*", "-Noise$2");
            } else if (cmd.matches(".+\\s-m(\\s+)(bicubic|bilinear|nearest|avir|de-nearest).*")) {
                modelName = cmd.replaceFirst(".+\\s-m(\\s+)(bicubic|bilinear|nearest|lancir|avir|de-nearest).*",
                        "Classical-$2");
            } else if (cmd.matches(".*waifu2x.+models-(cugan|cunet|upconv).*")) {
                modelName = cmd.replaceFirst(".*waifu2x.+models-(cugan|cunet|upconv_7_photo|upconv_7_anime).*",
                        "Waifu2x-$1");
            } else if (cmd.startsWith("./magick") && parsedArgs.contains("input.png")) {
                if (cmd.contains("-filter"))
                    modelName = cmd.replaceFirst(".*-filter\\s+(\\w+).+", "Magick-$1");
                else
                    modelName = "Magick";
            } else if (cmd.startsWith("./mnnsr")) {
                if (cmd.matches(".+\\s-d\\s+\\d+\\s.*")) {
                    modelName = "MNNSR-Decensor" + cmd.replaceFirst(".+\\s-d\\s+(\\d+)\\s.*", "$1");
                } else {
                    String[] v = CommandListManager.getNameFromModelPath(cmd.replaceFirst(".+\\s-m(\\s+)(\\S+)\\s.*", "$2"), "MNNSR");
                    modelName = v[0];
                }
            }
        } else
            modelName = "SR";

        final boolean run_ncnn = bench_mark_mode || !modelName.equals("SR");
        boolean export_one_file = run_ncnn && (autoSave || (inputFile.isDirectory() && inputIsGifAnimation))
                && ShellUtils.containsArgumentValue(cmd, "output.png");
        if (bench_mark_mode) {
            export_one_file = false;
            runOnUiThread(() -> {
                menuProgress.setTitle(BUSY);
                sendNotification(this, BUSY, false);
            });
        }
        final boolean save = export_one_file;

        CommandBuilder builder = new CommandBuilder();
        builder.append(finalCmd);

        if (save) {
            String export_cmd = saveOutputCmd();
            if (inputIsGifAnimation)
                builder.append(";./magick -delay " + inputGifDelay + " output.png/* -loop 0 " + ShellUtils.escapeShellArgument(outputSavePath));
            else
                builder.append(";" + export_cmd);
        } else {
            outputSavePath = "";
        }

        final String executionCmd = builder.build();
        final String effectivelyFinalCmd = finalCmd;
        final boolean final_export_dir = export_dir;

        progressLogHelper = new ProgressLogHelper();
        // 捕获本次任务的日志助手，避免新任务替换字段后旧回调写错地方。
        final ProgressLogHelper taskLog = progressLogHelper;
        final String runModelName = modelName;

        if (isBound && processingService != null) {
            progressLogHelper.reset();
            final ProcessingService svc = processingService;
            final long[] taskToken = new long[1];
            svc.startTask(executionCmd, dir, notify, taskToken, new ImageProcessor.ProcessCallback() {
                @Override
                public void onProgress(String line) {
                    // 日志的写入与读取都放在 UI 线程，避免跨线程访问 StringBuilder。
                    runOnUiThread(() -> {
                        if (!svc.isCurrentTask(taskToken[0])) return;
                        // 诊断行不能因为 normal completion 先清掉 active token 而丢失。
                        taskLog.appendLine(line);
                        if (!svc.isActiveTask(taskToken[0])) return;
                        logTextView.setText(taskLog.getDisplayText());
                        if (taskLog.hasProgress() && menuProgress != null) {
                            menuProgress.setTitle(taskLog.getProgressText());
                        }
                    });
                }

                @Override
                public void onCompleted(String result, boolean success) {
                    // 收尾日志也放到 UI 队列，确保排在前面的进度 append 先执行，
                    // 不会因工作线程提前快照而丢失诊断输出。
                    runOnUiThread(() -> {
                        if (!svc.isCurrentTask(taskToken[0])) return;
                        if (result != null && !result.trim().isEmpty()) {
                            taskLog.appendLine(result);
                        }
                        String logResult = taskLog.getCompletionSummary(success, runModelName, run_ncnn);

                        if (bench_mark_mode) {
                            logResult = logResult.replace("\n", String.format(", Benchmark run on %s\n%s",
                                    DeviceInfo.getConfigStr(useCPU, tileSize), DeviceInfo.getInfo(MainActivity.this)));
                        }

                        taskLog.appendLine(logResult);
                        String finalLog = taskLog.getFullLog();
                        log = finalLog;

                        logTextView.setText(finalLog);
                        if (menuProgress != null)
                            menuProgress.setTitle(success ? DONE : ERR);
                        boolean forceShow = !success && notify == 3;
                        sendNotification(MainActivity.this, success ? DONE : ERR, forceShow);

                        if (keepScreen) {
                            logTextView.setKeepScreenOn(false);
                        }

                        if (success) {
                            if (save) {
                                if (!outputFile.exists()) {
                                    Toast.makeText(getApplicationContext(), R.string.output_not_exits, Toast.LENGTH_SHORT)
                                            .show();
                                } else {
                                    checkSaveOutput();
                                }
                            } else if (final_export_dir) {
                                Toast.makeText(getApplicationContext(), R.string.save_succeed, Toast.LENGTH_SHORT).show();
                            }

                            if (!save && inputFile.isDirectory()) {
                                if (inputIsGifAnimation)
                                    scanFiles(new String[] { outputSavePath });
                                else {
                                    File[] files = inputFile.listFiles();
                                    if (files != null) {
                                        List<String> outputPaths = new ArrayList<>();
                                        for (File file : files) {
                                            outputPaths.add(savePath + File.separator + file.getName());
                                        }
                                        scanFiles(outputPaths.toArray(new String[0]));
                                    }
                                }
                            }

                            boolean showImgView = (effectivelyFinalCmd.contains("output.png"));
                            if (showImgView) {
                                if (outputFile.exists() && outputFile.isFile()) {
                                    updateImage(dir + "/output.png", String.format("%s\n%s", getString(R.string.hr), log),
                                            false);
                                } else if (inputIsGifAnimation && outputFile.isDirectory()) {
                                    File[] gifFrames = outputFile.listFiles();
                                    if (gifFrames != null && gifFrames.length > 1) {
                                        updateImage(gifFrames[0].getPath(),
                                                String.format("%s\n%s", getString(R.string.hr), log), false);
                                    } else {
                                        updateImage(dir + "/input.png", String.format("%s\n%s", getString(R.string.lr), log),
                                                false);
                                    }
                                } else {
                                    updateImage(dir + "/input.png", String.format("%s\n%s", getString(R.string.lr), log),
                                            false);
                                }
                            }
                            if (!effectivelyFinalCmd.contains("output.png"))
                                setPreviewVisible(false);
                        } else {
                            if (!effectivelyFinalCmd.contains("output.png"))
                                setPreviewVisible(false);
                        }
                    });
                }

                @Override
                public void onError(String error) {
                    runOnUiThread(() -> {
                        if (!svc.isCurrentTask(taskToken[0])) return;
                        logTextView.append("\n" + getString(R.string.error_prefix) + error);
                        if (menuProgress != null) menuProgress.setTitle(ERR);
                        sendNotification(MainActivity.this, ERR, true);

                        if (keepScreen) {
                            logTextView.setKeepScreenOn(false);
                        }
                    });
                }

                @Override
                public void onCancelled() {
                    runOnUiThread(() -> {
                        if (!svc.isCurrentTask(taskToken[0])) return;
                        logTextView.append("\n" + getString(R.string.batch_stopped));
                        if (menuProgress != null) menuProgress.setTitle("");
                        if (keepScreen) {
                            logTextView.setKeepScreenOn(false);
                        }
                    });
                }
            });
        } else {
            Toast.makeText(this, R.string.service_not_bound, Toast.LENGTH_SHORT).show();
            return false;
        }

        return true;
    }

    /** 处理依赖 input.png 的命令前，确保后台导入已完成。
     * 输出标记本身不是就绪证明：只有先写入 input.png 的同一段命令才可豁免。
     */
    private boolean blockIfInputNotReady(String cmd) {
        if (cmd == null) return false;
        if (!(inputLoading || !inputReady)) return false;
        boolean usesInputAsSource = false;
        boolean inputAvailable = false;
        for (java.util.List<String> args : ShellUtils.getArgumentGroups(cmd)) {
            boolean producesInput = false;
            for (int i = 0; i < args.size(); i++) {
                if (!"input.png".equals(args.get(i))) continue;
                String prev = i > 0 ? args.get(i - 1) : "";
                if ("-o".equals(prev) || "--output".equals(prev)) {
                    producesInput = true;
                } else if (!inputAvailable) {
                    usesInputAsSource = true;
                }
            }
            // 一段命令若同时读取和写入 input.png，写入不能反向证明读取已就绪。
            if (producesInput && !usesInputAsSource && args.size() > 2) inputAvailable = true;
        }
        if (usesInputAsSource && !inputAvailable) {
            Toast.makeText(this,
                    inputLoading ? R.string.input_loading : R.string.input_not_ready,
                    Toast.LENGTH_SHORT).show();
            return true;
        }
        return false;
    }

    private void stopCommand() {
        if (isBound && processingService != null) {
            // UI 状态由 ProcessCallback.onCancelled() 统一清理。
            processingService.cancelTask();
        }
    }

    private boolean inputIsGifAnimation;
    private int inputGifDelay;

    /**
     * 保存文件
     *
     * @param in   输出的文件流
     * @param path 输出的文件路径，路径为空时保存为input.png
     * @return 是否保存成功
     */
    private boolean saveInputImage(@NonNull InputStream in, String path, long batchId, String stageRel) {

        Log.i("saveInputImage", "start ");
        // 批次已被替换则绝不写文件：旧 worker 不能破坏新批次的暂存/发布结果。
        if (!isCurrentImportBatch(batchId) || stageRel == null || stageRel.isEmpty()) {
            closeQuietly(in);
            return false;
        }
        final String stageRoot = dir + "/" + stageRel;
        new File(stageRoot).mkdirs();
        inputIsGifAnimation = false;
        boolean inputOneImage = false;
        if (path.isEmpty()) {
            inputOneImage = true;
            path = stageRoot + "/input.png";
        }
        File file = new File(path);
        // 多图导入的目标位于暂存目录的 input.png/ 下，需先建立父目录。
        File parent = file.getParentFile();
        if (parent != null) parent.mkdirs();

        if (file.exists()) {
            file.delete();
        }
        try {

            byte[] buffer = new byte[4112];
            int read;

            int match = -1;

            if ((read = in.read(buffer)) != -1) {
                if (prePng) {
                    match = PreprocessToPng.match(buffer);
                    if (match >= 0) {
                        file = new File(stageRoot + "/tmp");
                        if (file.exists()) {
                            file.delete();
                        }
                    }
                }
            }

            file.createNewFile();
            OutputStream outStream = new FileOutputStream(file);
            if (read > 0) {
                outStream.write(buffer, 0, read);
            }

            while ((read = in.read(buffer)) != -1) {
                outStream.write(buffer, 0, read);
            }

            outStream.flush();
            outStream.close();

            if (match >= 0) {
                if (PreprocessToPng.isHeif(match) || PreprocessToPng.isAVIF(match)) {
                    Bitmap bitmap = BitmapFactory.decodeFile(stageRoot + "/tmp");
                    if (bitmap == null) {
                        Log.e("saveInputImage", "cannot decode HEIF/AVIF input");
                        closeQuietly(in);
                        return false;
                    }

                    try (FileOutputStream out = new FileOutputStream(path)) {
                        bitmap.compress(Bitmap.CompressFormat.PNG, 100, out);
                        out.flush();
                    } catch (IOException e) {
                        e.printStackTrace();
                        closeQuietly(in);
                        return false;
                    }
                } else if (preFrame && inputOneImage && PreprocessToPng.isGIF(match)) {
                    // 如果输入一个文件，且文件为多帧gif，则预处理为多个图片
                    inputGifDelay = get_gif_frame_delay(stageRoot + "/tmp");
                    inputIsGifAnimation = inputGifDelay > 0;
                    Log.i("inputGifDelay", "" + inputGifDelay + ", " + inputIsGifAnimation);
                    boolean converted;
                    if (inputIsGifAnimation) {
                        File stagedFrames = new File(stageRoot + "/input.png");
                        deleteFile(stagedFrames);
                        stagedFrames.mkdirs();
                        converted = run_command("./magick " + stageRel + "/tmp -coalesce -delay 0 "
                                + stageRel + "/input.png/%04d.png") && hasGifFrames(stageRoot);
                    } else {
                        converted = run_command("./magick " + stageRel + "/tmp "
                                + ShellUtils.escapeShellArgument(path));
                    }
                    if (!converted) {
                        closeQuietly(in);
                        return false;
                    }
                } else {
                    if (!run_command("./magick " + stageRel + "/tmp "
                            + ShellUtils.escapeShellArgument(path))) {
                        closeQuietly(in);
                        return false;
                    }
                }
            }

        } catch (IOException e) {
            e.printStackTrace();
            closeQuietly(in);
            return false;
        }
        closeQuietly(in);
        if (!isCurrentImportBatch(batchId)) {
            return false;
        }
        updateImage(dir + "/input.png", getString(R.string.lr), false);
        return true;
    }

    /** 整批成功后才把暂存目录发布为规范的 input.png（文件/目录）。 */
    private boolean publishImportStage(String stageRel) {
        if (stageRel == null || stageRel.isEmpty()) return false;
        File staged = new File(dir, stageRel + "/input.png");
        if (!staged.exists()) return false;
        File target = new File(dir, "input.png");
        deleteFile(target);
        boolean ok = staged.renameTo(target);
        if (!ok) {
            // 跨文件系统时 renameTo 可能失败，退化为递归复制。
            if (!copyRecursive(staged, target)) {
                return false;
            }
            deleteFile(staged);
        }
        cleanupStage(stageRel);
        return ok && target.exists();
    }

    private void cleanupStage(String stageRel) {
        if (stageRel != null && !stageRel.isEmpty()) {
            deleteFile(new File(dir, stageRel));
        }
    }

    private void cleanupOldStages(long currentId) {
        File[] stages = new File(dir).listFiles((d, name) -> name.startsWith("import_stage_"));
        if (stages == null) return;
        for (File stage : stages) {
            try {
                long id = Long.parseLong(stage.getName().substring("import_stage_".length()));
                if (id < currentId) deleteFile(stage);
            } catch (NumberFormatException ignored) {
                deleteFile(stage);
            }
        }
    }

    private static boolean copyRecursive(File src, File dst) {
        if (src.isDirectory()) {
            if (!dst.exists() && !dst.mkdirs()) return false;
            File[] children = src.listFiles();
            if (children == null) return false;
            for (File child : children) {
                if (!copyRecursive(child, new File(dst, child.getName()))) return false;
            }
            return true;
        }
        try (java.io.InputStream in = new java.io.FileInputStream(src);
             java.io.OutputStream out = new java.io.FileOutputStream(dst)) {
            byte[] buf = new byte[8192];
            int r;
            while ((r = in.read(buf)) != -1) out.write(buf, 0, r);
            return true;
        } catch (Exception e) {
            return false;
        }
    }

    /** GIF 多帧转换后必须真的产出帧文件，否则视为转换失败。 */
    private boolean hasGifFrames(String stageRoot) {
        File framesDir = new File(stageRoot + "/input.png");
        if (!framesDir.isDirectory()) return false;
        File[] frames = framesDir.listFiles((d, name) -> new File(d, name).isFile() && name.toLowerCase().endsWith(".png"));
        return frames != null && frames.length > 0;
    }

    private static void closeQuietly(InputStream in) {
        if (in != null) {
            try {
                in.close();
            } catch (IOException ignored) {
                // 关闭失败无需中断流程
            }
        }
    }

    /** 预览区只在“图片可见”与“空状态”之间切换，避免卡片残留空白。 */
    private void setPreviewVisible(boolean visible) {
        if (imageView != null) imageView.setVisibility(visible ? View.VISIBLE : View.GONE);
        if (previewEmpty != null) previewEmpty.setVisibility(visible ? View.GONE : View.VISIBLE);
    }

    private void updateImage(final String path, String text, boolean keepScreen) {
        Log.i("saveInputImage", "runOnUiThread");
        File file = new File(path);
        runOnUiThread(() -> {
            if (file.exists()) {
                if (file.isDirectory()) {
                    File[] children = file.listFiles();
                    if (children != null && children.length > 0) {
                        setPreviewVisible(true);
                        imageView.setImage(ImageSource.uri(children[0].getPath()));
                        Log.i("saveInputImage", "finish, directory");
                    } else {
                        setPreviewVisible(false);
                        Log.i("saveInputImage", "finish, empty directory");
                    }
                    logTextView.setText(text);
                } else {
                    setPreviewVisible(true);
                    imageView.setImage(ImageSource.uri(path));
                    logTextView.setText(getImageResolation(file, text));
                    Log.i("saveInputImage", "finish, file");
                }

            } else
                Log.i("saveInputImage", "skip");
            if (keepScreen) {
                logTextView.setKeepScreenOn(false);
            }

        });
    }

    private boolean run_fake_command(String q) {
        if (q == null)
            return true;
        if (q.isEmpty())
            return true;
        if (q.equals("help")) {
            showImage(titleFile, getString(R.string.default_log));
        } else if (q.equals("in")) {
            showImage(inputFile, getString(R.string.lr));
        } else if (q.equals("out")) {
            showImage(outputFile, getString(R.string.hr));
        } else if (q.startsWith("show ")) {
            String path = q.replaceFirst("\\s*show\\s+(\\S+)\\s*", "$1");
            File file = new File(path);
            if (!file.exists()) {
                path = dir + "/" + path;
                file = new File(path);
            }
            showImage(file, getString(R.string.show) + path);

        } else if (q.equals("none")) {
            showImage(null, getString(R.string.none_cleared));
        } else if (q.equals(CMD_RESET_CACHE)) {
            showImage(null, getString(R.string.menu_reset_cache) + "...");
            return false;
        } else
            return false;
        return true;
    }

    private void showImage(File file, String info) {
        if (file == null) {
            setPreviewVisible(false);
            logTextView.setText(info);
        } else if (file.exists() && (!file.isDirectory())) {
            setPreviewVisible(true);
            imageView.setImage(ImageSource.uri(file.getAbsolutePath()));
            logTextView.setText(getImageResolation(file, info));
        } else if (file.isDirectory()) {
            setPreviewVisible(false);
            File[] files = file.listFiles();
            if (files == null || files.length < 1) {
                logTextView.setText(getString(R.string.image_not_exists));
            } else
                logTextView.setText(getString(R.string.image_is_directory));
        } else {
            setPreviewVisible(false);
            logTextView.setText(getString(R.string.image_not_exists));
        }
    }

    private static String getImageResolation(File file, String info) {
        if (info.trim().contains("\n"))
            return info;

        BitmapFactory.Options options = new BitmapFactory.Options();
        options.inJustDecodeBounds = true; // 仅解码边界信息
        BitmapFactory.decodeFile(file.getAbsolutePath(), options);
        int width = options.outWidth;
        int height = options.outHeight;
        if (width > 0 && height > 0)
            return info + " " + width + "x" + height;
        return info;
    }

    /**
     * 通知android媒体库更新文件
     */
    private void scanFiles(String[] filePath) {
        Log.i("scanFiles()", "length=" + filePath.length);
        try {
            MediaScannerConnection.scanFile(getApplicationContext(), filePath, null,
                    (path, uri) -> {
                        Log.i("TAG", "Scanned " + path + ":");
                        Log.i("TAG", "-> uri=" + uri);
                    });
        } catch (Exception e) {
            e.printStackTrace();
        }
    }

    private void checkSaveOutput() {
        File file = new File(outputSavePath);
        if (file.exists()) {
            Intent intent = new Intent(Intent.ACTION_MEDIA_SCANNER_SCAN_FILE);
            Uri uri = Uri.fromFile(file);
            intent.setData(uri);
            sendBroadcast(intent);
            Toast.makeText(getApplicationContext(), R.string.save_succeed, Toast.LENGTH_SHORT).show();
        } else {
            Toast.makeText(getApplicationContext(), R.string.save_fail, Toast.LENGTH_SHORT).show();
        }
    }

    // 生成输出图片的保存命令。采用"延迟转义"策略：在字符串构建阶段不进行转义，仅在最终返回时统一转义。
    private String saveOutputCmd() {

        SimpleDateFormat f = new SimpleDateFormat("MMdd_HHmmss");
        outputSavePath = savePath + File.separator;
        switch (name) {
            case 0:
                outputSavePath += modelName + "_" + f.format(new Date());
                break;
            case 1:
                outputSavePath += inputFileName + "_" + modelName + "_" + f.format(new Date());
                break;
            case 2:
                outputSavePath += inputFileName + "_" + modelName;
                break;
            case 3:
                outputSavePath += inputFileName + "_" + f.format(new Date());
                break;
            case 4:
                outputSavePath += inputFileName;
                break;
            default:
                outputSavePath += "output";
        }

        String cmd;
        if (inputIsGifAnimation) {
            outputSavePath += ".gif";
            cmd = ("cp " + dir + "/output.gif");
        } else if (format == 0) {
            outputSavePath += ".png";
            cmd = ("cp " + dir + "/output.png");
        } else {
            // 其他格式需要使用image magic进行转换，会额外消耗时间。但是为了方便，没有写到新线程上。
            // progress.setTitle(BUSY);
            if (format == 1) {
                outputSavePath += ".webp";
                cmd = ("./magick output.png");
            } else if (format == 2) {
                outputSavePath += ".gif";
                cmd = ("./magick output.png");
            } else if (format == 3) {
                outputSavePath += ".heic";
                cmd = ("./magick output.png");
            } else {
                outputSavePath += ".jpg";
                String q = formats[format].replaceAll("[a-zA-Z%\\s]+", "");
                if (q.length() > 0) {
                    cmd = ("./magick output.png -quality " + q);
                } else
                    cmd = ("./magick output.png");
            }
        }

        return cmd + " " + ShellUtils.escapeShellArgument(outputSavePath);
    }

}
