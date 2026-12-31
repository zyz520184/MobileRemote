package com.mibox.remote.sup;

import android.accessibilityservice.AccessibilityService;
import android.os.Bundle;
import android.view.accessibility.AccessibilityEvent;
import android.view.accessibility.AccessibilityNodeInfo;

import java.util.ArrayList;
import java.util.List;

/**
 * 无障碍辅助：抓界面文字、点文字、往焦点输入框写字。
 * 超级遥控的主控制走 root 注入，这里只作辅助。
 */
public class KeyService extends AccessibilityService {

    private static volatile KeyService inst;
    public static volatile String lastErr = "";

    public static KeyService get() {
        return inst;
    }

    @Override
    protected void onServiceConnected() {
        super.onServiceConnected();
        inst = this;
        Logx.i("a11y", "connected");
    }

    @Override
    public void onAccessibilityEvent(AccessibilityEvent event) {
    }

    @Override
    public void onInterrupt() {
    }

    @Override
    public void onDestroy() {
        if (inst == this) inst = null;
        super.onDestroy();
    }

    public String topPackage() {
        try {
            AccessibilityNodeInfo root = getRootInActiveWindow();
            if (root != null && root.getPackageName() != null) {
                return root.getPackageName().toString();
            }
        } catch (Throwable ignored) {
        }
        return "";
    }

    /** 当前界面所有可见文字（去重、限量），每行一条 */
    public List<String> allTexts(int limit) {
        List<String> out = new ArrayList<String>();
        try {
            AccessibilityNodeInfo root = getRootInActiveWindow();
            if (root != null) collect(root, out, limit, 0);
        } catch (Throwable t) {
            lastErr = String.valueOf(t);
        }
        return out;
    }

    private void collect(AccessibilityNodeInfo node, List<String> out, int limit, int depth) {
        if (node == null || out.size() >= limit || depth > 40) return;
        try {
            CharSequence t = node.getText();
            if (t == null || t.length() == 0) t = node.getContentDescription();
            if (t != null && t.length() > 0) {
                String s = t.toString().trim();
                if (s.length() > 0 && !out.contains(s)) out.add(s);
            }
            for (int i = 0; i < node.getChildCount(); i++) {
                collect(node.getChild(i), out, limit, depth + 1);
                if (out.size() >= limit) return;
            }
        } catch (Throwable ignored) {
        }
    }

    /** 点界面上文字包含 text 的可点元素（找不到可点父级就点自身） */
    public boolean clickText(String text) {
        if (text == null || text.length() == 0) return false;
        try {
            AccessibilityNodeInfo root = getRootInActiveWindow();
            if (root == null) return false;
            List<AccessibilityNodeInfo> found = root.findAccessibilityNodeInfosByText(text);
            if (found == null) return false;
            for (int i = 0; i < found.size(); i++) {
                AccessibilityNodeInfo n = found.get(i);
                while (n != null) {
                    if (n.isClickable()) {
                        return n.performAction(AccessibilityNodeInfo.ACTION_CLICK);
                    }
                    n = n.getParent();
                }
            }
        } catch (Throwable t) {
            lastErr = String.valueOf(t);
        }
        return false;
    }

    /** 往当前焦点输入框写字 */
    public boolean setText(String text) {
        try {
            AccessibilityNodeInfo root = getRootInActiveWindow();
            if (root == null) return false;
            AccessibilityNodeInfo focus = root.findFocus(AccessibilityNodeInfo.FOCUS_INPUT);
            if (focus == null) return false;
            Bundle args = new Bundle();
            args.putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, text);
            return focus.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args);
        } catch (Throwable t) {
            lastErr = String.valueOf(t);
            return false;
        }
    }

    public boolean global(int action) {
        try {
            return performGlobalAction(action);
        } catch (Throwable t) {
            lastErr = String.valueOf(t);
            return false;
        }
    }
}
