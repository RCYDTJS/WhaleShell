package com.DR.RF.ui;

import android.content.Context;

import androidx.appcompat.app.AlertDialog;

/**
 * 0.1.26.4：统一弹窗入口。所有 AlertDialog 改用它创建，show()/create() 后自动把
 * 标题、正文、列表项、按钮等界面文案按系统语言本地化。
 */
public class LocalizedAlertDialogBuilder extends AlertDialog.Builder {

    public LocalizedAlertDialogBuilder(Context context) {
        super(context);
    }

    public LocalizedAlertDialogBuilder(Context context, int themeResId) {
        super(context, themeResId);
    }

    @Override
    public AlertDialog show() {
        AlertDialog dialog = super.show();
        Localizer.localizeDialog(dialog);
        return dialog;
    }

    @Override
    public AlertDialog create() {
        AlertDialog dialog = super.create();
        Localizer.localizeDialog(dialog);
        return dialog;
    }
}
