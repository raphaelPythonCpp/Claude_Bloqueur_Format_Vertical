import java.util.ArrayList;
import java.util.List;

import fr.bloqueur.vertical.core.Node;

/** Un arbre d'écran simulé, pour les tests. */
final class FakeNode implements Node {
    private String id = "", className = "android.view.View", text = "", desc = "";
    private boolean visible = true, selected, checkable, scrollable, longClickable, focused;
    private int left, top, right = 1080, bottom = 2340;
    private final List<Node> children = new ArrayList<>();

    static FakeNode node(String className, Node... children) {
        FakeNode n = new FakeNode();
        n.className = className;
        for (Node c : children) n.children.add(c);
        return n;
    }

    static FakeNode window(Node... children) {
        return node("android.widget.FrameLayout", children);
    }

    FakeNode id(String v) { id = v; return this; }
    FakeNode text(String v) { text = v; return this; }
    FakeNode desc(String v) { desc = v; return this; }
    FakeNode hidden() { visible = false; return this; }
    FakeNode select() { selected = true; return this; }
    FakeNode checkbox() { checkable = true; return this; }
    FakeNode scroll() { scrollable = true; return this; }
    FakeNode longPress() { longClickable = true; return this; }
    FakeNode focus() { focused = true; return this; }
    FakeNode at(int l, int t, int r, int b) { left = l; top = t; right = r; bottom = b; return this; }

    @Override public String id() { return id; }
    @Override public String className() { return className; }
    @Override public String text() { return text; }
    @Override public String desc() { return desc; }
    @Override public boolean visible() { return visible; }
    @Override public boolean selected() { return selected; }
    @Override public boolean checkable() { return checkable; }
    @Override public boolean scrollable() { return scrollable; }
    @Override public boolean longClickable() { return longClickable; }
    @Override public boolean focused() { return focused; }
    @Override public int left() { return left; }
    @Override public int top() { return top; }
    @Override public int right() { return right; }
    @Override public int bottom() { return bottom; }
    @Override public int childCount() { return children.size(); }
    @Override public Node child(int i) { return children.get(i); }

    @Override
    public List<Node> findById(String fullId) {
        List<Node> out = new ArrayList<>();
        collect(this, out, fullId);
        return out;
    }

    private static void collect(Node n, List<Node> out, String id) {
        if (n.id().equals(id)) out.add(n);
        for (int i = 0; i < n.childCount(); i++) collect(n.child(i), out, id);
    }
}
