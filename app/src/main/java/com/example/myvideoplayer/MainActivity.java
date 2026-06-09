package com.example.myvideoplayer;

import android.Manifest;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.media.AudioManager;
import android.media.MediaPlayer;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.view.SurfaceHolder;
import android.view.SurfaceView;
import android.view.View;
import android.widget.Button;
import android.widget.SeekBar;
import android.widget.TextView;
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.app.ActivityCompat;
import androidx.core.content.ContextCompat;

import java.io.IOException;

/**
 * “我的视频播放器”主活动。
 *
 * 主要功能：
 *  1. 使用 SurfaceView 作为视频显示载体；
 *  2. 通过 SurfaceHolder.Callback 监听 Surface 的创建/销毁；
 *  3. 使用 MediaPlayer 完成视频的解码、声音与画面的同步播放；
 *  4. 提供 播放 / 暂停 / 停止 控制；
 *  5. 通过 SeekBar 显示播放进度并支持拖动定位；
 *  6. 支持的格式由系统 MediaPlayer 决定（mp4 / 3gp / mkv / webm 等）。
 */
public class MainActivity extends AppCompatActivity
        implements SurfaceHolder.Callback {

    private static final int REQ_PERMISSION = 100;
    private static final int REQ_PICK_VIDEO = 200;

    // 默认网络示例视频（联网时可直接播放，验证音画功能）
    private static final String DEFAULT_VIDEO =
            "https://commondatastorage.googleapis.com/gtv-videos-bucket/sample/BigBuckBunny.mp4";

    private SurfaceView surfaceView;
    private SurfaceHolder surfaceHolder;
    private MediaPlayer mediaPlayer;

    private Button btnPlay;
    private Button btnPause;
    private Button btnStop;
    private Button btnOpen;
    private SeekBar seekBar;
    private TextView tvTime;

    // 记录暂停时的播放位置，用于 Surface 重建后恢复
    private int pausePosition = 0;
    private boolean isPrepared = false;

    // 默认播放 res/raw 下的示例视频，也可改为 SD 卡文件路径
    private Uri videoUri;

    // 进度更新线程
    private final android.os.Handler handler = new android.os.Handler();
    private final Runnable updateProgress = new Runnable() {
        @Override
        public void run() {
            if (mediaPlayer != null && mediaPlayer.isPlaying()) {
                int current = mediaPlayer.getCurrentPosition();
                int total = mediaPlayer.getDuration();
                seekBar.setProgress(current);
                tvTime.setText(formatTime(current) + " / " + formatTime(total));
                handler.postDelayed(this, 500);
            }
        }
    };

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_main);

        initViews();

        // 默认使用网络示例视频；也可点击“打开”从本机选择视频文件
        videoUri = Uri.parse(DEFAULT_VIDEO);

        // 初始化 SurfaceHolder 并注册回调
        surfaceHolder = surfaceView.getHolder();
        surfaceHolder.addCallback(this);

        requestPermissionIfNeeded();
    }

    private void initViews() {
        surfaceView = findViewById(R.id.surfaceView);
        btnPlay = findViewById(R.id.btnPlay);
        btnPause = findViewById(R.id.btnPause);
        btnStop = findViewById(R.id.btnStop);
        btnOpen = findViewById(R.id.btnOpen);
        seekBar = findViewById(R.id.seekBar);
        tvTime = findViewById(R.id.tvTime);

        btnPlay.setOnClickListener(v -> play());
        btnPause.setOnClickListener(v -> pause());
        btnStop.setOnClickListener(v -> stop());
        btnOpen.setOnClickListener(v -> openVideoPicker());

        seekBar.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override
            public void onProgressChanged(SeekBar seekBar, int progress, boolean fromUser) {
                if (fromUser && mediaPlayer != null && isPrepared) {
                    mediaPlayer.seekTo(progress);
                }
            }

            @Override
            public void onStartTrackingTouch(SeekBar seekBar) { }

            @Override
            public void onStopTrackingTouch(SeekBar seekBar) { }
        });
    }

    private void requestPermissionIfNeeded() {
        String perm = Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU
                ? Manifest.permission.READ_MEDIA_VIDEO
                : Manifest.permission.READ_EXTERNAL_STORAGE;
        if (ContextCompat.checkSelfPermission(this, perm)
                != PackageManager.PERMISSION_GRANTED) {
            ActivityCompat.requestPermissions(this, new String[]{perm}, REQ_PERMISSION);
        }
    }

    /** 打开系统文件选择器挑选本机视频 */
    private void openVideoPicker() {
        Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT);
        intent.addCategory(Intent.CATEGORY_OPENABLE);
        intent.setType("video/*");
        startActivityForResult(intent, REQ_PICK_VIDEO);
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode == REQ_PICK_VIDEO && resultCode == RESULT_OK && data != null) {
            videoUri = data.getData();
            pausePosition = 0;
            // 重新创建播放器加载新视频
            releaseMediaPlayer();
            if (surfaceHolder != null && surfaceHolder.getSurface().isValid()) {
                createMediaPlayer(surfaceHolder);
            }
            Toast.makeText(this, "已选择视频，点击播放", Toast.LENGTH_SHORT).show();
        }
    }

    // ============ SurfaceHolder.Callback ============

    @Override
    public void surfaceCreated(@NonNull SurfaceHolder holder) {
        // Surface 准备好后创建 MediaPlayer，并把画面输出到该 Surface
        createMediaPlayer(holder);
    }

    @Override
    public void surfaceChanged(@NonNull SurfaceHolder holder, int format, int width, int height) {
        // Surface 尺寸变化时无需特殊处理
    }

    @Override
    public void surfaceDestroyed(@NonNull SurfaceHolder holder) {
        // Surface 销毁（如锁屏、退到后台）时记录位置并释放
        if (mediaPlayer != null) {
            pausePosition = mediaPlayer.getCurrentPosition();
            releaseMediaPlayer();
        }
    }

    // ============ MediaPlayer 控制 ============

    private void createMediaPlayer(SurfaceHolder holder) {
        try {
            mediaPlayer = new MediaPlayer();
            mediaPlayer.setAudioStreamType(AudioManager.STREAM_MUSIC);
            mediaPlayer.setDataSource(this, videoUri);
            // 将视频画面绑定到 SurfaceHolder
            mediaPlayer.setDisplay(holder);

            mediaPlayer.setOnPreparedListener(mp -> {
                isPrepared = true;
                seekBar.setMax(mp.getDuration());
                tvTime.setText("00:00 / " + formatTime(mp.getDuration()));
                // 恢复之前的播放位置
                if (pausePosition > 0) {
                    mp.seekTo(pausePosition);
                }
            });

            mediaPlayer.setOnCompletionListener(mp -> {
                seekBar.setProgress(0);
                pausePosition = 0;
                tvTime.setText("播放完成");
            });

            mediaPlayer.setOnErrorListener((mp, what, extra) -> {
                Toast.makeText(this, "播放出错：what=" + what, Toast.LENGTH_SHORT).show();
                return true;
            });

            mediaPlayer.prepareAsync();
        } catch (IOException e) {
            Toast.makeText(this, "视频加载失败：" + e.getMessage(), Toast.LENGTH_LONG).show();
        }
    }

    private void play() {
        if (mediaPlayer != null && isPrepared && !mediaPlayer.isPlaying()) {
            mediaPlayer.start();
            handler.post(updateProgress);
        }
    }

    private void pause() {
        if (mediaPlayer != null && mediaPlayer.isPlaying()) {
            mediaPlayer.pause();
            pausePosition = mediaPlayer.getCurrentPosition();
        }
    }

    private void stop() {
        if (mediaPlayer != null && isPrepared) {
            mediaPlayer.seekTo(0);
            mediaPlayer.pause();
            pausePosition = 0;
            seekBar.setProgress(0);
            tvTime.setText("00:00 / " + formatTime(mediaPlayer.getDuration()));
        }
    }

    private void releaseMediaPlayer() {
        handler.removeCallbacks(updateProgress);
        if (mediaPlayer != null) {
            if (mediaPlayer.isPlaying()) {
                mediaPlayer.stop();
            }
            mediaPlayer.release();
            mediaPlayer = null;
            isPrepared = false;
        }
    }

    private String formatTime(int millis) {
        int totalSec = millis / 1000;
        int min = totalSec / 60;
        int sec = totalSec % 60;
        return String.format("%02d:%02d", min, sec);
    }

    @Override
    protected void onPause() {
        super.onPause();
        pause();
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        releaseMediaPlayer();
    }
}
