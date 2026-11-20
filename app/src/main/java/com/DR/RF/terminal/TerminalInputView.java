package com.DR.RF.terminal;

import android.content.Context;
import android.text.InputType;
import android.util.AttributeSet;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.View;
import android.view.inputmethod.BaseInputConnection;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputConnection;

/**
 * Termux 风格的隐藏输入视图：
 * 界面上不可见（1dp），只负责和输入法建立 InputConnection，
 * 把输入法提交的字符/退格/回车通过回调交给终端页面处理。
 *
 * 这样不需要可见输入框，点终端区域即可打字，回车执行后还能继续输入。
 */
public class TerminalInputView extends View {

    public interface Listener {
        void onCommittedText(String text);

        void onComposingText(String text);

        void onBackspace(int count);

        void onEnter();

        void onTap();
    }

    private Listener listener;

    public TerminalInputView(Context context) {
        super(context);
        init();
    }

    public TerminalInputView(Context context, AttributeSet attrs) {
        super(context, attrs);
        init();
    }

    public TerminalInputView(Context context, AttributeSet attrs, int defStyleAttr) {
        super(context, attrs, defStyleAttr);
        init();
    }

    private void init() {
        setFocusable(true);
        setFocusableInTouchMode(true);
        setClickable(true);
    }

    public void setListener(Listener listener) {
        this.listener = listener;
    }

    @Override
    public boolean onTouchEvent(MotionEvent event) {
        if (event.getAction() == MotionEvent.ACTION_UP) {
            if (listener != null) {
                listener.onTap();
            }
        }
        return true;
    }

    @Override
    public boolean onCheckIsTextEditor() {
        // 必须声明是文本编辑器，否则部分 ROM/兼容层的输入法不会为这个隐藏视图弹出键盘
        return true;
    }

    @Override
    public InputConnection onCreateInputConnection(EditorInfo outAttrs) {
        // 注意：不要用 TYPE_TEXT_VARIATION_VISIBLE_PASSWORD / TYPE_NULL，
        // 否则鸿蒙等系统会把输入法切换成“安全键盘”，无法读取剪贴板、也没有正常的粘贴菜单。
        outAttrs.inputType = InputType.TYPE_CLASS_TEXT
                | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS;
        outAttrs.initialCapsMode = 0;
        outAttrs.imeOptions = EditorInfo.IME_ACTION_GO
                | EditorInfo.IME_FLAG_NO_EXTRACT_UI
                | EditorInfo.IME_FLAG_NO_FULLSCREEN;
        return new BaseInputConnection(this, false) {
            @Override
            public boolean commitText(CharSequence text, int newCursorPosition) {
                if (listener != null && text != null) {
                    listener.onCommittedText(text.toString());
                }
                return true;
            }

            @Override
            public boolean setComposingText(CharSequence text, int newCursorPosition) {
                if (listener != null) {
                    listener.onComposingText(text == null ? "" : text.toString());
                }
                return true;
            }

            @Override
            public boolean finishComposingText() {
                if (listener != null) {
                    listener.onComposingText("");
                }
                return true;
            }

            @Override
            public boolean deleteSurroundingText(int beforeLength, int afterLength) {
                if (listener != null && beforeLength > 0) {
                    listener.onBackspace(beforeLength);
                }
                return true;
            }

            @Override
            public boolean sendKeyEvent(KeyEvent event) {
                if (event.getAction() != KeyEvent.ACTION_DOWN) {
                    return true;
                }
                int code = event.getKeyCode();
                if (code == KeyEvent.KEYCODE_ENTER
                        || code == KeyEvent.KEYCODE_NUMPAD_ENTER
                        || code == KeyEvent.KEYCODE_DPAD_CENTER) {
                    if (listener != null) {
                        listener.onEnter();
                    }
                    return true;
                }
                if (code == KeyEvent.KEYCODE_DEL) {
                    if (listener != null) {
                        listener.onBackspace(1);
                    }
                    return true;
                }
                int unicode = event.getUnicodeChar(event.getMetaState());
                if (unicode != 0 && !event.isCtrlPressed() && !event.isAltPressed()) {
                    if (listener != null) {
                        listener.onCommittedText(String.valueOf((char) unicode));
                    }
                    return true;
                }
                return false;
            }

            @Override
            public boolean performEditorAction(int editorAction) {
                if (listener != null) {
                    listener.onEnter();
                }
                return true;
            }
        };
    }

    @Override
    public boolean onKeyDown(int keyCode, KeyEvent event) {
        if (keyCode == KeyEvent.KEYCODE_ENTER
                || keyCode == KeyEvent.KEYCODE_NUMPAD_ENTER
                || keyCode == KeyEvent.KEYCODE_DPAD_CENTER) {
            if (listener != null) {
                listener.onEnter();
            }
            return true;
        }
        if (keyCode == KeyEvent.KEYCODE_DEL) {
            if (listener != null) {
                listener.onBackspace(1);
            }
            return true;
        }
        int unicode = event.getUnicodeChar(event.getMetaState());
        if (unicode != 0 && !event.isCtrlPressed()) {
            if (listener != null) {
                listener.onCommittedText(String.valueOf((char) unicode));
            }
            return true;
        }
        return super.onKeyDown(keyCode, event);
    }
}
