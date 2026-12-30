package fr.bloqueur.vertical;

import android.graphics.Rect;
import android.view.accessibility.AccessibilityNodeInfo;

import java.util.ArrayList;
import java.util.List;

import fr.bloqueur.vertical.core.Node;

/** Adaptateur entre l'arbre d'accessibilité d'Android et la logique de détection. */
final class AndroidNode implements Node {
    private final AccessibilityNodeInfo info;
    private Rect bounds;

    AndroidNode(AccessibilityNodeInfo info) {
        this.info = info;
    }

    /** Racine d'une fenêtre : ses limites sont celles de la fenêtre. */
    AndroidNode(AccessibilityNodeInfo info, Rect window) {
        this.info = info;
        this.bounds = window;
    }

    private Rect bounds() {
        if (bounds == null) {
            bounds = new Rect();
            info.getBoundsInScreen(bounds);
        }
        return bounds;
    }

    private static String str(CharSequence s) {
        return s == null ? "" : s.toString();
    }

    @Override
    public String id() {
        return str(info.getViewIdResourceName());
    }

    @Override
    public String className() {
        return str(info.getClassName());
    }

    @Override
    public String text() {
        return str(info.getText());
    }

    @Override
    public String desc() {
        return str(info.getContentDescription());
    }

    @Override
    public boolean visible() {
        return info.isVisibleToUser();
    }

    @Override
    public boolean selected() {
        return info.isSelected();
    }

    @Override
    public boolean checkable() {
        return info.isCheckable();
    }

    @Override
    public boolean scrollable() {
        return info.isScrollable();
    }

    @Override
    public boolean longClickable() {
        return info.isLongClickable();
    }

    @Override
    public boolean focused() {
        return info.isFocused();
    }

    @Override
    public int left() {
        return bounds().left;
    }

    @Override
    public int top() {
        return bounds().top;
    }

    @Override
    public int right() {
        return bounds().right;
    }

    @Override
    public int bottom() {
        return bounds().bottom;
    }

    @Override
    public int childCount() {
        return info.getChildCount();
    }

    @Override
    public Node child(int i) {
        AccessibilityNodeInfo c = info.getChild(i);
        return c == null ? null : new AndroidNode(c);
    }

    @Override
    public List<Node> findById(String fullId) {
        return wrap(info.findAccessibilityNodeInfosByViewId(fullId));
    }

    private static List<Node> wrap(List<AccessibilityNodeInfo> list) {
        List<Node> out = new ArrayList<>();
        if (list != null) {
            for (AccessibilityNodeInfo n : list) {
                if (n != null) out.add(new AndroidNode(n));
            }
        }
        return out;
    }
}
