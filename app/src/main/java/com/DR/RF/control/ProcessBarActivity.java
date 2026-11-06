package com.DR.RF.control;

import android.app.Activity;
import android.os.Bundle;
import android.widget.ProgressBar;
import android.widget.TextView;

import com.DR.RF.R;
import com.DR.RF.filelogic.FileInfo;
import com.DR.RF.filelogic.FileScanner;

import java.util.Map;

/**
 * 扫描进度页：先用 FileScanner.countFiles() 统计总数，再扫描并在进度条上显示真实进度。
 */
public class ProcessBarActivity extends Activity {

    private ProgressBar progressBar;
    private TextView statusText;
    private TextView detailText;
    private FileScanner scanner;

    @Override
    public void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_process_bar);

        progressBar = findViewById(R.id.progress_bar);
        statusText = findViewById(R.id.scan_status);
        detailText = findViewById(R.id.scan_detail);

        scanner = new FileScanner(getFilesDir());
        startScan();
    }

    private void startScan() {
        progressBar.setIndeterminate(true);
        progressBar.setProgress(0);
        statusText.setText("正在统计文件数量…");
        detailText.setText("");

        new Thread(new Runnable() {
            @Override
            public void run() {
                // 第一次遍历：只统计文件总数，给进度条确定最大值
                final int total = scanner.countFiles();
                runOnUiThread(new Runnable() {
                    @Override
                    public void run() {
                        if (isFinishing() || isDestroyed()) return;
                        progressBar.setIndeterminate(false);
                        progressBar.setMax(Math.max(total, 1));
                        progressBar.setProgress(0);
                        statusText.setText("共 " + total + " 个文件，开始扫描…");
                    }
                });

                // 第二次遍历：真正扫描，同时通过回调上报进度
                Map<String, FileInfo> map = scanner.scan(new FileScanner.ScanProgressListener() {
                    @Override
                    public void onProgress(final int scannedFiles, final String currentPath) {
                        runOnUiThread(new Runnable() {
                            @Override
                            public void run() {
                                if (isFinishing() || isDestroyed()) return;
                                progressBar.setProgress(scannedFiles);
                                statusText.setText("已扫描 " + scannedFiles + " / " + total);
                                detailText.setText(currentPath);
                            }
                        });
                    }

                    @Override
                    public void onFinished(final int totalFiles) {
                        runOnUiThread(new Runnable() {
                            @Override
                            public void run() {
                                if (isFinishing() || isDestroyed()) return;
                                progressBar.setIndeterminate(false);
                                progressBar.setProgress(progressBar.getMax());
                                statusText.setText("扫描完成，共 " + totalFiles + " 个文件");
                                detailText.setText("");
                            }
                        });
                    }
                });

                // 扫描结果这里只做演示，不保存；如需保存可调用 scanner.saveState(map)
                if (map == null) {
                    return;
                }
            }
        }).start();
    }
}
