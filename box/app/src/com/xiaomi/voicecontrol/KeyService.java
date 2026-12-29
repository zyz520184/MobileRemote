package com.xiaomi.voicecontrol;

import android.accessibilityservice.AccessibilityService;
import android.accessibilityservice.AccessibilityServiceInfo;
import android.graphics.Rect;
import android.os.Build;
import android.os.Bundle;
import android.view.accessibility.AccessibilityEvent;
import android.view.accessibility.AccessibilityNodeInfo;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * 无障碍服务：中文文本注入、主页/返回全局动作、按文字点击、滚动、长按。
 */
public class KeyService extends AccessibilityService {

    private static KeyService inst;

    public static KeyService get() {
        return inst;
    }

    @Override
    public void onServiceConnected() {
        inst = this;
        Log.init(this);
        Log.i("a11y", "无障碍服务已连接");
        try {
            HttpService.start(this);
        } catch (Throwable ignored) {
        }
        try {
            AccessibilityServiceInfo info = getServiceInfo();
            if (info != null) {
                info.flags |= AccessibilityServiceInfo.FLAG_RETRIEVE_INTERACTIVE_WINDOWS
                        | AccessibilityServiceInfo.FLAG_INCLUDE_NOT_IMPORTANT_VIEWS;
                setServiceInfo(info);
            }
        } catch (Throwable ignored) {
        }
    }

    @Override
    public void onAccessibilityEvent(AccessibilityEvent event) {
    }

    @Override
    public void onInterrupt() {
    }

    @Override
    public void onDestroy() {
        inst = null;
        Log.w("a11y", "无障碍服务被销毁（被系统杀掉或权限被关）");
        super.onDestroy();
    }

    /** 把文字直接写进当前焦点输入框，中文也支持 */
    public boolean setText(String text) {
        if (Build.VERSION.SDK_INT < 21) return false;
        try {
            AccessibilityNodeInfo root = getRootInActiveWindow();
            if (root == null) return false;
            AccessibilityNodeInfo f = root.findFocus(AccessibilityNodeInfo.FOCUS_INPUT);
            if (f == null) f = root.findFocus(AccessibilityNodeInfo.FOCUS_ACCESSIBILITY);
            if (f == null) return false;
            Bundle b = new Bundle();
            b.putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, text);
            return f.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, b);
        } catch (Throwable t) {
            return false;
        }
    }

    public static volatile String lastErr = "";
    public static volatile String lastTapErr = "";

    public boolean global(int action) {
        try {
            boolean ok = performGlobalAction(action);
            lastErr = ok ? "ok" : "false:" + action;
            return ok;
        } catch (Throwable t) {
            lastErr = String.valueOf(t);
            return false;
        }
    }

    // ---------------- 按文字点击 ----------------

    private static String label(AccessibilityNodeInfo n) {
        if (n == null) return null;
        CharSequence t = n.getText();
        if (t != null && t.length() > 0) return t.toString();
        CharSequence d = n.getContentDescription();
        if (d != null && d.length() > 0) return d.toString();
        return null;
    }

    private static boolean clickableUp(AccessibilityNodeInfo n, int depth) {
        AccessibilityNodeInfo cur = n;
        while (cur != null && depth-- > 0) {
            if (cur.isClickable()) return true;
            cur = cur.getParent();
        }
        return false;
    }

    /** 当前界面所有带字的节点（含不可点），用来抓应用自己弹出的手机输入地址 */
    public List<String> allTexts(int limit) {
        List<String> out = new ArrayList<String>();
        try {
            AccessibilityNodeInfo root = getRootInActiveWindow();
            if (root == null) return out;
            walkAll(root, out, limit, 0);
        } catch (Throwable t) {
            lastTapErr = "texts:" + t;
        }
        return out;
    }

    private void walkAll(AccessibilityNodeInfo n, List<String> out, int limit, int depth) {
        if (n == null || out.size() >= limit || depth > 40) return;
        String lb = label(n);
        if (lb != null) {
            String s = lb.trim();
            if (s.length() > 0 && s.length() <= 300) out.add(s);
        }
        int cc = 0;
        try {
            cc = n.getChildCount();
        } catch (Throwable ignored) {
        }
        for (int i = 0; i < cc && out.size() < limit; i++) {
            try {
                walkAll(n.getChild(i), out, limit, depth + 1);
            } catch (Throwable ignored) {
            }
        }
    }

    /** 罗列当前界面里可点的文字（给手机端做"点一下"列表） */
    public List<String> clickables(int limit) {
        List<String> out = new ArrayList<String>();
        try {
            AccessibilityNodeInfo root = getRootInActiveWindow();
            if (root == null) return out;
            Set<String> seen = new LinkedHashSet<String>();
            walk(root, seen, out, limit, 0);
        } catch (Throwable t) {
            lastTapErr = "nodes:" + t;
        }
        return out;
    }

    private void walk(AccessibilityNodeInfo n, Set<String> seen, List<String> out, int limit, int depth) {
        if (n == null || out.size() >= limit || depth > 40) return;
        String lb = label(n);
        if (lb != null) {
            lb = lb.trim();
            if (lb.length() >= 1 && lb.length() <= 40 && (n.isClickable() || clickableUp(n, 4)) && !seen.contains(lb)) {
                seen.add(lb);
                out.add(lb);
            }
        }
        int cc = 0;
        try {
            cc = n.getChildCount();
        } catch (Throwable ignored) {
        }
        for (int i = 0; i < cc && out.size() < limit; i++) {
            try {
                walk(n.getChild(i), seen, out, limit, depth + 1);
            } catch (Throwable ignored) {
            }
        }
    }

    /** 轻点「确定」的智能版：无障碍焦点 → 鼠标选中位置 → 常见确定文字，逐个试 */
    public boolean tapSmart() {
        try {
            AccessibilityNodeInfo root = getRootInActiveWindow();
            if (root == null) {
                lastTapErr = "no-root";
                return false;
            }
            AccessibilityNodeInfo f = root.findFocus(AccessibilityNodeInfo.FOCUS_ACCESSIBILITY);
            if (f != null && clickNodeOrUp(f)) {
                lastTapErr = "focus-ok";
                return true;
            }
            if (selL >= 0) {
                List<AccessibilityNodeInfo> list = new ArrayList<AccessibilityNodeInfo>();
                collect(root, list, 0);
                for (int i = 0; i < list.size(); i++) {
                    AccessibilityNodeInfo n = list.get(i);
                    Rect r = new Rect();
                    n.getBoundsInScreen(r);
                    if (r.left == selL && r.top == selT && r.right == selR && r.bottom == selB
                            && clickNodeOrUp(n)) {
                        lastTapErr = "sel-ok";
                        return true;
                    }
                }
                // 选中的那层可能只是文字，落在它上面的可点容器也算
                AccessibilityNodeInfo hit = hitAt(root, (selL + selR) / 2, (selT + selB) / 2, 0);
                if (hit != null && clickNodeOrUp(hit)) {
                    lastTapErr = "hit-ok";
                    return true;
                }
            }
            String[] ws = {"确定", "确认", "OK", "播放", "进入", "打开"};
            for (int i = 0; i < ws.length; i++) {
                AccessibilityNodeInfo hit = find(root, ws[i], true, 0);
                if (hit == null) hit = find(root, ws[i], false, 0);
                if (hit != null && clickNodeOrUp(hit)) {
                    lastTapErr = "word-ok:" + ws[i];
                    return true;
                }
            }
            // 实在没目标：点屏幕上离中间最近的那一项（电视上通常就是当前焦点）
            AccessibilityNodeInfo near = hitAt(root, 960, 540, 0);
            if (near == null) {
                List<AccessibilityNodeInfo> list = new ArrayList<AccessibilityNodeInfo>();
                collect(root, list, 0);
                int bestD = Integer.MAX_VALUE;
                Rect nr = new Rect();
                for (int i = 0; i < list.size(); i++) {
                    AccessibilityNodeInfo n = list.get(i);
                    boolean clk;
                    try {
                        clk = n.isClickable();
                    } catch (Throwable t) {
                        clk = false;
                    }
                    if (!clk) continue;
                    nr.setEmpty();
                    n.getBoundsInScreen(nr);
                    int d2 = Math.abs(nr.centerX() - 960) + Math.abs(nr.centerY() - 540) * 2;
                    if (d2 < bestD) {
                        bestD = d2;
                        near = n;
                    }
                }
            }
            if (near != null && clickNodeOrUp(near)) {
                lastTapErr = "near-ok";
                return true;
            }
            lastTapErr = "none";
            return false;
        } catch (Throwable t) {
            lastTapErr = "smart:" + t;
            return false;
        }
    }

    /** 按文字找到节点并点击（文字全等优先，其次包含） */
    public boolean clickText(final String text) {
        if (text == null || text.length() == 0) return false;
        try {
            AccessibilityNodeInfo root = getRootInActiveWindow();
            if (root == null) {
                lastTapErr = "no-root";
                return false;
            }
            AccessibilityNodeInfo hit = find(root, text, true, 0);
            if (hit == null) hit = find(root, text, false, 0);
            if (hit == null) {
                lastTapErr = "not-found:" + text;
                return false;
            }
            boolean ok = clickNodeOrUp(hit);
            lastTapErr = ok ? "ok:" + text : "noclick:" + text;
            return ok;
        } catch (Throwable t) {
            lastTapErr = "tap:" + t;
            return false;
        }
    }

    private AccessibilityNodeInfo find(AccessibilityNodeInfo n, String text, boolean exact, int depth) {
        if (n == null || depth > 40) return null;
        String lb = label(n);
        if (lb != null) {
            String s = lb.trim();
            if (exact ? s.equals(text) : s.contains(text)) return n;
        }
        int cc = 0;
        try {
            cc = n.getChildCount();
        } catch (Throwable ignored) {
        }
        for (int i = 0; i < cc; i++) {
            try {
                AccessibilityNodeInfo r = find(n.getChild(i), text, exact, depth + 1);
                if (r != null) return r;
            } catch (Throwable ignored) {
            }
        }
        return null;
    }

    private boolean clickNodeOrUp(AccessibilityNodeInfo n) {
        AccessibilityNodeInfo cur = n;
        int depth = 0;
        while (cur != null && depth++ < 6) {
            try {
                if (cur.isClickable() && cur.performAction(AccessibilityNodeInfo.ACTION_CLICK)) return true;
            } catch (Throwable ignored) {
            }
            try {
                cur = cur.getParent();
            } catch (Throwable t) {
                return false;
            }
        }
        try {
            AccessibilityNodeInfo f = n.getParent();
            if (f != null && f.performAction(AccessibilityNodeInfo.ACTION_CLICK)) return true;
        } catch (Throwable ignored) {
        }
        return false;
    }

    // ---------------- 滚动 / 长按 ----------------

    public boolean scroll(boolean down) {
        try {
            AccessibilityNodeInfo root = getRootInActiveWindow();
            if (root == null) return false;
            AccessibilityNodeInfo sc = findScrollable(root, 0);
            if (sc == null) {
                lastTapErr = "no-scroll";
                return false;
            }
            boolean ok = sc.performAction(down
                    ? AccessibilityNodeInfo.ACTION_SCROLL_FORWARD
                    : AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD);
            lastTapErr = ok ? "scroll-ok" : "scroll-false";
            return ok;
        } catch (Throwable t) {
            lastTapErr = "scroll:" + t;
            return false;
        }
    }

    /** 左右滑：优先水平滚动动作，不行再退回"前/后滚动" */
    public boolean scrollX(boolean right) {
        try {
            AccessibilityNodeInfo root = getRootInActiveWindow();
            if (root == null) return false;
            AccessibilityNodeInfo sc = findScrollable(root, 0);
            if (sc == null) {
                lastTapErr = "no-scroll";
                return false;
            }
            boolean ok = false;
            try {
                ok = sc.performAction(right ? 0x20000 : 0x10000);
            } catch (Throwable ignored) {
            }
            if (!ok) {
                ok = sc.performAction(right
                        ? AccessibilityNodeInfo.ACTION_SCROLL_FORWARD
                        : AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD);
            }
            lastTapErr = ok ? "scrollx-ok" : "scrollx-false";
            return ok;
        } catch (Throwable t) {
            lastTapErr = "scrollx:" + t;
            return false;
        }
    }

    private AccessibilityNodeInfo findScrollable(AccessibilityNodeInfo n, int depth) {
        if (n == null || depth > 40) return null;
        try {
            if (n.isScrollable()) return n;
        } catch (Throwable ignored) {
        }
        int cc = 0;
        try {
            cc = n.getChildCount();
        } catch (Throwable ignored) {
        }
        for (int i = 0; i < cc; i++) {
            try {
                AccessibilityNodeInfo r = findScrollable(n.getChild(i), depth + 1);
                if (r != null) return r;
            } catch (Throwable ignored) {
            }
        }
        return null;
    }

    /** 长按焦点项（电视上常见：长按弹出菜单） */
    public boolean longClickFocus() {
        try {
            AccessibilityNodeInfo root = getRootInActiveWindow();
            if (root == null) return false;
            AccessibilityNodeInfo f = root.findFocus(AccessibilityNodeInfo.FOCUS_ACCESSIBILITY);
            if (f == null) f = root.findFocus(AccessibilityNodeInfo.FOCUS_INPUT);
            AccessibilityNodeInfo cur = f;
            int d = 0;
            while (cur != null && d++ < 6) {
                try {
                    if (cur.isLongClickable() && cur.performAction(AccessibilityNodeInfo.ACTION_LONG_CLICK)) {
                        lastTapErr = "long-ok";
                        return true;
                    }
                } catch (Throwable ignored) {
                }
                cur = cur.getParent();
            }
            lastTapErr = "long-none";
            return false;
        } catch (Throwable t) {
            lastTapErr = "long:" + t;
            return false;
        }
    }

    // ---- 鼠标模式：手指滑一下，选中框就跳到屏幕上该方向最近的元素 ----
    private static int selL = -1, selT = -1, selR = -1, selB = -1;

    public boolean movePointer(String dir) {
        try {
            AccessibilityNodeInfo root = getRootInActiveWindow();
            if (root == null) {
                lastTapErr = "no-root";
                return false;
            }
            List<AccessibilityNodeInfo> list = new ArrayList<AccessibilityNodeInfo>();
            collect(root, list, 0);
            if (list.isEmpty()) {
                lastTapErr = "no-target";
                return false;
            }
            // 刚进鼠标模式：先把选中框落在离屏幕中心最近的那一项上（优先可点的）
            if ("init".equals(dir)) {
                AccessibilityNodeInfo near = null;
                int bestD = Integer.MAX_VALUE;
                Rect nr = new Rect();
                for (int pass = 0; pass < 2 && near == null; pass++) {
                    for (int i = 0; i < list.size(); i++) {
                        AccessibilityNodeInfo n = list.get(i);
                        nr.setEmpty();
                        n.getBoundsInScreen(nr);
                        if (pass == 0) {
                            boolean clk;
                            try {
                                clk = n.isClickable();
                            } catch (Throwable t) {
                                clk = false;
                            }
                            if (!clk) continue;
                        }
                        int d2 = Math.abs(nr.centerX() - 960) + Math.abs(nr.centerY() - 540) * 2;
                        if (d2 < bestD) {
                            bestD = d2;
                            near = n;
                        }
                    }
                }
                if (near == null) {
                    lastTapErr = "no-target";
                    return false;
                }
                nr.setEmpty();
                near.getBoundsInScreen(nr);
                selL = nr.left;
                selT = nr.top;
                selR = nr.right;
                selB = nr.bottom;
                near.performAction(AccessibilityNodeInfo.ACTION_ACCESSIBILITY_FOCUS);
                lastTapErr = "";
                return true;
            }
            int cx, cy;
            if (selL >= 0) {
                cx = (selL + selR) / 2;
                cy = (selT + selB) / 2;
            } else {
                AccessibilityNodeInfo f = root.findFocus(AccessibilityNodeInfo.FOCUS_ACCESSIBILITY);
                Rect fr = new Rect();
                if (f != null) {
                    f.getBoundsInScreen(fr);
                    selL = fr.left;
                    selT = fr.top;
                    selR = fr.right;
                    selB = fr.bottom;
                    cx = fr.centerX();
                    cy = fr.centerY();
                } else {
                    cx = 960;
                    cy = 540;
                }
            }
            AccessibilityNodeInfo best = null;
            int bestScore = Integer.MAX_VALUE;
            Rect br = new Rect();
            for (int i = 0; i < list.size(); i++) {
                AccessibilityNodeInfo n = list.get(i);
                br.setEmpty();
                n.getBoundsInScreen(br);
                int mx = br.centerX(), my = br.centerY();
                if (mx == cx && my == cy) continue;
                int dx = mx - cx, dy = my - cy;
                int pri, sec;
                if ("left".equals(dir)) {
                    if (dx > -4) continue;
                    pri = -dx;
                    sec = Math.abs(dy);
                } else if ("right".equals(dir)) {
                    if (dx < 4) continue;
                    pri = dx;
                    sec = Math.abs(dy);
                } else if ("up".equals(dir)) {
                    if (dy > -4) continue;
                    pri = -dy;
                    sec = Math.abs(dx);
                } else {
                    if (dy < 4) continue;
                    pri = dy;
                    sec = Math.abs(dx);
                }
                int score = pri + sec * 3;
                if (score < bestScore) {
                    bestScore = score;
                    best = n;
                }
            }
            if (best == null) {
                lastTapErr = "no-dir";
                return false;
            }
            br.setEmpty();
            best.getBoundsInScreen(br);
            selL = br.left;
            selT = br.top;
            selR = br.right;
            selB = br.bottom;
            if (!best.performAction(AccessibilityNodeInfo.ACTION_ACCESSIBILITY_FOCUS)) {
                best.performAction(AccessibilityNodeInfo.ACTION_FOCUS);
            }
            lastTapErr = "";
            return true;
        } catch (Throwable t) {
            lastTapErr = "mv:" + t;
            return false;
        }
    }

    /** 鼠标模式轻点：点掉当前选中的那个元素，没选过就退化成「确定」 */
    public boolean clickPointer() {
        try {
            AccessibilityNodeInfo root = getRootInActiveWindow();
            if (root == null || selL < 0) return clickText("确定");
            List<AccessibilityNodeInfo> list = new ArrayList<AccessibilityNodeInfo>();
            collect(root, list, 0);
            for (int i = 0; i < list.size(); i++) {
                AccessibilityNodeInfo n = list.get(i);
                Rect r = new Rect();
                n.getBoundsInScreen(r);
                if (r.left == selL && r.top == selT && r.right == selR && r.bottom == selB) {
                    if (clickNodeOrUp(n)) {
                        lastTapErr = "p-ok";
                        return true;
                    }
                }
            }
            lastTapErr = "p-none";
            return false;
        } catch (Throwable t) {
            lastTapErr = "pc:" + t;
            return false;
        }
    }

    /** 清掉鼠标记忆位置，换应用时页面会调一次 */
    public static void resetPointer() {
        selL = -1;
        selT = -1;
        selR = -1;
        selB = -1;
    }

    /** 点 (x,y) 处包含它的、面积最小的可点节点 */
    private AccessibilityNodeInfo hitAt(AccessibilityNodeInfo n, int x, int y, int depth) {
        if (n == null || depth > 24) return null;
        AccessibilityNodeInfo best = null;
        Rect r = new Rect();
        try {
            n.getBoundsInScreen(r);
            if (r.contains(x, y) && n.isClickable() && n.isVisibleToUser()) best = n;
            int c = n.getChildCount();
            for (int i = 0; i < c; i++) {
                AccessibilityNodeInfo sub = hitAt(n.getChild(i), x, y, depth + 1);
                if (sub != null) {
                    Rect sr = new Rect();
                    sub.getBoundsInScreen(sr);
                    if (best == null) {
                        best = sub;
                    } else {
                        Rect br = new Rect();
                        best.getBoundsInScreen(br);
                        if (sr.width() * sr.height() < br.width() * br.height()) best = sub;
                    }
                }
            }
        } catch (Throwable ignored) {
        }
        return best;
    }

    private void collect(AccessibilityNodeInfo n, List<AccessibilityNodeInfo> out, int depth) {
        if (n == null || depth > 24 || out.size() > 240) return;
        try {
            if (n.isVisibleToUser() && (n.isClickable() || n.isFocusable())) {
                Rect r = new Rect();
                n.getBoundsInScreen(r);
                // 整屏大的容器当目标没意义，跳过
                if (r.width() < 1850 || r.height() < 1000) out.add(n);
            }
            int c = n.getChildCount();
            for (int i = 0; i < c; i++) collect(n.getChild(i), out, depth + 1);
        } catch (Throwable ignored) {
        }
    }

    /** 当前前台包名，页面用来按应用换布局 */
    public String topPackage() {
        try {
            AccessibilityNodeInfo root = getRootInActiveWindow();
            if (root == null) return "";
            CharSequence p = root.getPackageName();
            return p == null ? "" : p.toString();
        } catch (Throwable t) {
            return "";
        }
    }
}
