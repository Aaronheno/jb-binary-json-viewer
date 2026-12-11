package io.github.aaronheno.binaryjson;

import com.intellij.openapi.Disposable;
import com.intellij.openapi.actionSystem.ActionUpdateThread;
import com.intellij.openapi.actionSystem.AnAction;
import com.intellij.openapi.actionSystem.AnActionEvent;
import com.intellij.openapi.actionSystem.DefaultActionGroup;
import com.intellij.openapi.application.ReadAction;
import com.intellij.openapi.editor.Document;
import com.intellij.openapi.editor.Editor;
import com.intellij.openapi.editor.EditorFactory;
import com.intellij.openapi.fileTypes.FileType;
import com.intellij.openapi.fileTypes.FileTypeManager;
import com.intellij.openapi.fileTypes.PlainTextFileType;
import com.intellij.openapi.fileTypes.UnknownFileType;
import com.intellij.openapi.ide.CopyPasteManager;
import com.intellij.openapi.project.DumbAwareAction;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.util.Disposer;
import com.intellij.openapi.util.text.StringUtil;
import com.intellij.openapi.vfs.VirtualFile;
import com.intellij.ui.ColoredTreeCellRenderer;
import com.intellij.ui.DocumentAdapter;
import com.intellij.ui.EditorNotificationPanel;
import com.intellij.ui.OnePixelSplitter;
import com.intellij.ui.PopupHandler;
import com.intellij.ui.ScrollPaneFactory;
import com.intellij.ui.SearchTextField;
import com.intellij.ui.SimpleTextAttributes;
import com.intellij.ui.components.JBLabel;
import com.intellij.ui.treeStructure.Tree;
import com.intellij.util.ui.JBUI;
import com.intellij.util.ui.UIUtil;
import io.github.aaronheno.binaryjson.core.Decoder;
import io.github.aaronheno.binaryjson.core.Format;
import io.github.aaronheno.binaryjson.core.Json;
import io.github.aaronheno.binaryjson.core.Node;
import java.awt.BorderLayout;
import java.awt.datatransfer.StringSelection;
import java.io.BufferedInputStream;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import javax.swing.BoxLayout;
import javax.swing.JPanel;
import javax.swing.JTree;
import javax.swing.event.DocumentEvent;
import javax.swing.event.TreeModelListener;
import javax.swing.tree.TreeModel;
import javax.swing.tree.TreePath;

/** The viewer: summary and problems on top, the tree on the left, JSON text on the right, the selected item's details below. */
final class ViewerPanel extends JPanel {
  // shortcut: JSON text is cut at 2M characters to keep the editor responsive, page it if people need the full text
  static final int MAX_JSON_CHARS = 2_000_000;
  // shortcut: the tree lists the first 10,000 children of a container because JTree sizes every row on the UI thread
  // (200,000 rows froze it for seconds), page the rest in if people need them in the tree
  static final int MAX_ROWS = 10_000;
  // shortcut: opening and each filter keystroke expand at most 20,000 rows for the same reason, expand the rest lazily if
  // people want more open at once
  private static final int EXPAND_ROWS = 20_000;
  // each expandPath costs time in proportion to the rows already open: 10,000 one-item containers took 3.7 s
  private static final int EXPAND_PATHS = 400;

  record Loaded(Decoder.Result result, String json, boolean jsonComplete) {}

  final Loaded loaded;
  final Tree tree;
  /** The tree's right-click actions. */
  final DefaultActionGroup actions = new DefaultActionGroup();
  private final Node root;
  private final JBLabel status = new JBLabel(" ");

  /** Runs off the UI thread: streams the file through the decoder and renders the JSON text. */
  static Loaded load(Format format, VirtualFile file) {
    // not VirtualFile.getInputStream(): it drops a leading byte-order mark, and binary data may start with FF FE or EF BB BF
    try {
      Path path = file.getFileSystem().getNioPath(file);
      if (path != null) {
        try (InputStream in = new BufferedInputStream(Files.newInputStream(path), 1 << 16)) {
          return load(format, in, Files.size(path));
        }
      }
      // shortcut: files inside archives or other virtual file systems are read whole, stream them if large ones turn up
      byte[] bytes = ReadAction.compute(file::contentsToByteArray);
      return load(format, new ByteArrayInputStream(bytes), bytes.length);
    } catch (IOException e) {
      Node empty = new Node(Node.Kind.ARRAY, null, -1, "sequence", 0);
      return new Loaded(new Decoder.Result(format, file.getLength(), empty, 0, 0, 0, "cannot read the file: " + e.getMessage(), 0, false), "", true);
    }
  }

  static Loaded load(Format format, InputStream in, long size) {
    Decoder.Result r = Decoder.decode(format, in, size);
    StringBuilder sb = new StringBuilder();
    boolean complete = Json.write(r.root(), sb, MAX_JSON_CHARS);
    return new Loaded(r, sb.toString(), complete);
  }

  ViewerPanel(Project project, Loaded loaded, Disposable parent) {
    super(new BorderLayout());
    this.loaded = loaded;
    Decoder.Result r = loaded.result();
    root = r.root();

    tree = new Tree(new NodeModel(root, null, loaded.jsonComplete()));
    tree.setCellRenderer(new Renderer());
    tree.setShowsRootHandles(true);
    tree.addTreeSelectionListener(e -> showDetails());
    installActions();
    expand(2);

    SearchTextField search = new SearchTextField(false);
    search.getTextEditor().getEmptyText().setText("Filter by key or value");
    search.addDocumentListener(new DocumentAdapter() {
      @Override
      protected void textChanged(DocumentEvent e) {
        filter(search.getText().trim());
      }
    });

    JPanel header = new JPanel(new BorderLayout(JBUI.scale(8), 0));
    header.setBorder(JBUI.Borders.empty(4, 8));
    header.add(new JBLabel(summary(r)), BorderLayout.CENTER);
    header.add(search, BorderLayout.EAST);
    JPanel north = new JPanel();
    north.setLayout(new BoxLayout(north, BoxLayout.Y_AXIS));
    north.add(header);
    if (r.problem() != null) north.add(problemPanel(r));

    Document doc = EditorFactory.getInstance().createDocument(loaded.json());
    doc.setReadOnly(true);
    Editor jsonEditor = EditorFactory.getInstance().createEditor(doc, project, jsonFileType(), true);
    Disposer.register(parent, () -> EditorFactory.getInstance().releaseEditor(jsonEditor));
    JBLabel note = new JBLabel("Approximate JSON: extended JSON for binary, dates and tags"
        + (loaded.jsonComplete() ? "" : "; cut at " + String.format("%,d", MAX_JSON_CHARS) + " characters"));
    note.setToolTipText("Values plain JSON cannot hold are written as extended-JSON objects such as {\"$binary\": \u2026}, "
        + "{\"$date\": \u2026} or {\"$tag\": n, \"$value\": \u2026}. Non-string map keys become strings.");
    note.setComponentStyle(UIUtil.ComponentStyle.SMALL);
    note.setForeground(UIUtil.getContextHelpForeground());
    note.setBorder(JBUI.Borders.empty(2, 6));
    JPanel jsonPanel = new JPanel(new BorderLayout());
    jsonPanel.add(note, BorderLayout.NORTH);
    jsonPanel.add(jsonEditor.getComponent(), BorderLayout.CENTER);

    OnePixelSplitter split = new OnePixelSplitter(false, 0.55f);
    split.setFirstComponent(ScrollPaneFactory.createScrollPane(tree, true));
    split.setSecondComponent(jsonPanel);

    status.setBorder(JBUI.Borders.empty(3, 8));
    add(north, BorderLayout.NORTH);
    add(split, BorderLayout.CENTER);
    add(status, BorderLayout.SOUTH);
  }

  private static String summary(Decoder.Result r) {
    String values = r.topLevel() == 1 ? "1 value" : String.format("%,d top-level values (sequence)", r.topLevel());
    return r.format().title + "  \u00b7  " + values + "  \u00b7  " + String.format("%,d items", r.nodes())
        + "  \u00b7  " + StringUtil.formatFileSize(r.size());
  }

  private static EditorNotificationPanel problemPanel(Decoder.Result r) {
    String where = String.format("byte %,d (0x%X)", r.problemOffset(), r.problemOffset());
    EditorNotificationPanel p;
    if (r.limited()) {
      p = new EditorNotificationPanel(EditorNotificationPanel.Status.Warning);
      p.setText("Partial view: " + r.problem() + " at " + where + " of " + String.format("%,d", r.size())
          + ". Everything before that point is shown; the rest of the file is not decoded.");
    } else {
      p = new EditorNotificationPanel(EditorNotificationPanel.Status.Error);
      p.setText("Decoding stopped at " + where + ": " + r.problem() + ". Everything decoded before that point is shown.");
    }
    return p;
  }

  private static FileType jsonFileType() {
    // JSON highlighting when the IDE has JSON support; plain text otherwise (the plugin depends only on the platform)
    FileType t = FileTypeManager.getInstance().getFileTypeByExtension("json");
    return t instanceof UnknownFileType ? PlainTextFileType.INSTANCE : t;
  }

  // ---- tree ----

  // shortcut: Copy Value copies the shown text, so strings and binaries over 64 KB come out clipped, re-read the bytes by offset if asked
  private void installActions() {
    actions.add(copyAction("Copy Value", n -> n.kind == Node.Kind.SCALAR || n.text != null ? n.text : Json.pretty(n, MAX_JSON_CHARS)));
    actions.add(copyAction("Copy JSON Path", n -> Json.path(selectedPath())));
    actions.add(copyAction("Copy as JSON", n -> Json.pretty(n, MAX_JSON_CHARS)));
    PopupHandler.installFollowingSelectionTreePopup(tree, actions, "BinaryJsonViewer");
  }

  /** Enabled only when an item is selected: the "more" row has nothing to copy. */
  private AnAction copyAction(String text, Function<Node, String> what) {
    return new DumbAwareAction(text) {
      @Override
      public ActionUpdateThread getActionUpdateThread() {
        return ActionUpdateThread.EDT; // reads the tree selection
      }

      @Override
      public void update(AnActionEvent e) {
        e.getPresentation().setEnabled(!selectedPath().isEmpty());
      }

      @Override
      public void actionPerformed(AnActionEvent e) {
        copy(what);
      }
    };
  }

  private List<Node> selectedPath() {
    TreePath p = tree.getSelectionPath();
    // the "more" row is not an item: nothing to show or copy
    return p == null || !(p.getLastPathComponent() instanceof Node) ? List.of() : Arrays.stream(p.getPath()).map(Node.class::cast).toList();
  }

  private void copy(Function<Node, String> what) {
    List<Node> path = selectedPath();
    if (!path.isEmpty()) CopyPasteManager.getInstance().setContents(new StringSelection(what.apply(path.get(path.size() - 1))));
  }

  private void showDetails() {
    List<Node> path = selectedPath();
    if (path.isEmpty()) {
      status.setText(" ");
      return;
    }
    Node n = path.get(path.size() - 1);
    status.setText(String.format("%s  \u00b7  offset %,d (0x%X)  \u00b7  %s  \u00b7  %s", n.type, n.offset, n.offset,
        n.length >= 0 ? String.format("%,d bytes", n.length) : "incomplete", Json.path(path)));
  }

  // shortcut: filtering runs on every keystroke on the UI thread, debounce or move off-thread if large files feel slow
  void filter(String query) {
    Map<Node, List<Node>> visible = null;
    if (!query.isEmpty()) {
      visible = new IdentityHashMap<>();
      mark(root, query, visible);
    }
    tree.setModel(new NodeModel(root, visible, loaded.jsonComplete()));
    expand(query.isEmpty() ? 2 : Integer.MAX_VALUE);
    status.setText(visible != null && visible.isEmpty() && !matches(root, query) ? "No matches" : " ");
  }

  /** True when n or something below it matches; records the visible children of every kept container. */
  private static boolean mark(Node n, String q, Map<Node, List<Node>> visible) {
    if (matches(n, q)) {
      showAll(n, visible);
      return true;
    }
    if (n.children == null) return false;
    List<Node> kept = new ArrayList<>();
    for (Node c : n.children) if (mark(c, q, visible)) kept.add(c);
    if (kept.isEmpty()) return false;
    visible.put(n, kept);
    return true;
  }

  private static void showAll(Node n, Map<Node, List<Node>> visible) {
    if (n.children == null) return;
    visible.put(n, n.children);
    for (Node c : n.children) showAll(c, visible);
  }

  private static boolean matches(Node n, String q) {
    return (n.key != null && StringUtil.containsIgnoreCase(n.key, q)) || (n.text != null && StringUtil.containsIgnoreCase(n.text, q));
  }

  private void expand(int levels) {
    expand(new TreePath(root), levels, new int[] {EXPAND_ROWS, EXPAND_PATHS});
  }

  /** budget[0] is the rows expanding may still add (the root always fits: at most MAX_ROWS + 1), budget[1] the containers it may still open. */
  private void expand(TreePath path, int levels, int[] budget) {
    NodeModel m = (NodeModel) tree.getModel();
    Node n = (Node) path.getLastPathComponent();
    int rows = m.getChildCount(n);
    if (levels <= 0 || rows > budget[0] || budget[1] <= 0) return;
    budget[0] -= rows;
    budget[1]--;
    tree.expandPath(path);
    int next = n.kind == Node.Kind.TAG ? levels : levels - 1; // a tag wrapper does not use up a level
    for (Node c : m.kids(n)) {
      if (budget[0] <= 0 || budget[1] <= 0) return;
      if (!m.isLeaf(c)) expand(path.pathByAddingChild(c), next, budget);
    }
  }

  /** The last row of a container with more than MAX_ROWS children in view, standing in for the count left out. */
  private record More(Node parent, int count, boolean jsonComplete) {
    @Override
    public String toString() {
      String what = parent.kind == Node.Kind.MAP ? (count == 1 ? "entry" : "entries") : (count == 1 ? "item" : "items");
      return String.format("\u2026 %,d more %s, not listed in the tree. ", count, what) + (jsonComplete ? "The JSON text shows them all."
          : String.format("The JSON text shows those within its first %,d characters.", MAX_JSON_CHARS));
    }
  }

  /** Immutable tree model straight over the decoded nodes; visible restricts children while filtering. */
  private record NodeModel(Node root, Map<Node, List<Node>> visible, boolean jsonComplete) implements TreeModel {
    /** Every child in this view, listed or not. */
    private List<Node> all(Object o) {
      if (!(o instanceof Node n)) return List.of();
      if (visible != null) return visible.getOrDefault(n, List.of());
      return n.children == null ? List.of() : n.children;
    }

    /** The children listed as rows, before any More row. */
    List<Node> kids(Object o) {
      List<Node> all = all(o);
      return all.size() > MAX_ROWS ? all.subList(0, MAX_ROWS) : all;
    }

    @Override
    public Object getRoot() {
      return root;
    }

    @Override
    public Object getChild(Object parent, int index) {
      List<Node> all = all(parent);
      return index < MAX_ROWS ? all.get(index) : new More((Node) parent, all.size() - MAX_ROWS, jsonComplete);
    }

    @Override
    public int getChildCount(Object parent) {
      return Math.min(all(parent).size(), MAX_ROWS + 1);
    }

    @Override
    public boolean isLeaf(Object node) {
      return all(node).isEmpty();
    }

    @Override
    public void valueForPathChanged(TreePath path, Object newValue) {}

    @Override
    public int getIndexOfChild(Object parent, Object child) {
      if (child instanceof More m) return m.parent() == parent && m.count() == all(parent).size() - MAX_ROWS ? MAX_ROWS : -1;
      return kids(parent).indexOf(child);
    }

    @Override
    public void addTreeModelListener(TreeModelListener l) {}

    @Override
    public void removeTreeModelListener(TreeModelListener l) {}
  }

  private static final class Renderer extends ColoredTreeCellRenderer {
    @Override
    public void customizeCellRenderer(JTree tree, Object value, boolean selected, boolean expanded, boolean leaf, int row, boolean hasFocus) {
      if (value instanceof More) {
        append(value.toString(), SimpleTextAttributes.GRAYED_ATTRIBUTES);
        return;
      }
      if (!(value instanceof Node n)) return;
      String key = n.index >= 0 ? "[" + n.index + "]" : n.key;
      if (key != null) append(clip(key) + ": ", SimpleTextAttributes.REGULAR_BOLD_ATTRIBUTES);
      append(clip(n.display()), SimpleTextAttributes.REGULAR_ATTRIBUTES);
      append("   " + n.type, SimpleTextAttributes.GRAYED_ATTRIBUTES);
      append(String.format("   @0x%X", n.offset) + (n.length >= 0 ? ", " + n.length + " B" : ""), SimpleTextAttributes.GRAYED_ATTRIBUTES);
      if (n.length < 0) append("   incomplete", SimpleTextAttributes.ERROR_ATTRIBUTES);
    }

    private static String clip(String s) {
      if (s.length() > 200) s = s.substring(0, 200) + "\u2026";
      return s.replace("\n", "\\n").replace("\r", "\\r").replace("\t", "\\t");
    }
  }
}
