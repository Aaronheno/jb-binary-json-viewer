package io.github.aaronheno.binaryjson;

import com.intellij.openapi.Disposable;
import com.intellij.openapi.actionSystem.AnAction;
import com.intellij.openapi.actionSystem.AnActionEvent;
import com.intellij.openapi.application.WriteAction;
import com.intellij.openapi.fileEditor.ex.FileEditorProviderManager;
import com.intellij.openapi.util.Disposer;
import com.intellij.openapi.util.io.FileUtil;
import com.intellij.openapi.vfs.LocalFileSystem;
import com.intellij.openapi.vfs.VirtualFile;
import com.intellij.openapi.vfs.newvfs.impl.VfsRootAccess;
import com.intellij.testFramework.PlatformTestUtil;
import com.intellij.testFramework.TestActionEvent;
import com.intellij.testFramework.fixtures.BasePlatformTestCase;
import com.intellij.ui.SimpleColoredComponent;
import io.github.aaronheno.binaryjson.core.Format;
import io.github.aaronheno.binaryjson.core.Node;
import java.awt.Component;
import java.awt.Container;
import java.awt.Graphics2D;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.nio.ByteBuffer;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import javax.imageio.ImageIO;
import javax.swing.tree.TreeModel;
import javax.swing.tree.TreePath;

public class ViewerEditorTest extends BasePlatformTestCase {
  @Override
  protected String getTestDataPath() {
    return "src/test/resources/fixtures";
  }

  /** Opens the file through the registered provider and waits for the background decode to reach the UI. */
  private ViewerPanel open(VirtualFile file, BinaryJsonFileType expectedType, Disposable lifetime) {
    assertSame(expectedType, file.getFileType());
    assertTrue(FileEditorProviderManager.getInstance().getProviderList(getProject(), file).stream()
        .anyMatch(p -> p instanceof ViewerProvider));
    ViewerProvider provider = new ViewerProvider();
    assertTrue(provider.accept(getProject(), file));
    ViewerEditor editor = (ViewerEditor) provider.createEditor(getProject(), file);
    Disposer.register(lifetime, editor);
    assertNotNull(editor.getComponent());
    PlatformTestUtil.waitForFuture(editor.loading, 30_000);
    PlatformTestUtil.dispatchAllInvocationEventsInIdeEventQueue();
    assertNotNull("viewer was not shown", editor.viewer);
    return editor.viewer;
  }

  private void checkFixture(String name, BinaryJsonFileType type, int topLevel, String jsonSnippet) {
    Disposable lifetime = Disposer.newDisposable();
    try {
      ViewerPanel v = open(myFixture.copyFileToProject(name), type, lifetime);
      assertNull(v.loaded.result().problem());
      assertEquals(topLevel, v.loaded.result().topLevel());
      assertTrue(v.loaded.jsonComplete());
      assertTrue(v.loaded.json(), v.loaded.json().contains(jsonSnippet));
      assertTrue(v.tree.getRowCount() > topLevel);
    } finally {
      Disposer.dispose(lifetime);
    }
  }

  public void testOpensMessagePack() {
    checkFixture("sample.msgpack", BinaryJsonFileType.MSGPACK, 3, "\"when\": {\"$date\": \"2023-11-14T22:13:20.123456789Z\"}");
  }

  public void testFilterKeepsMatchesAndTheirAncestors() {
    Disposable lifetime = Disposer.newDisposable();
    try {
      ViewerPanel v = open(myFixture.copyFileToProject("sample.msgpack"), BinaryJsonFileType.MSGPACK, lifetime);
      int all = v.tree.getRowCount();
      v.filter("TS"); // keys ts32 and ts96, case-insensitive
      assertEquals(4, v.tree.getRowCount()); // sequence, [0], ts32, ts96
      v.filter("deep"); // a matching container keeps its whole subtree: [[1, [2, [3]]]] is 6 more rows
      assertEquals(10, v.tree.getRowCount());
      v.filter("");
      assertEquals(all, v.tree.getRowCount());
    } finally {
      Disposer.dispose(lifetime);
    }
  }

  public void testOpensCbor() {
    checkFixture("sample.cbor", BinaryJsonFileType.CBOR, 3, "\"bignum\": 1208925819614629174706176");
  }

  public void testOpensBson() {
    checkFixture("sample.bson", BinaryJsonFileType.BSON, 3, "\"_id\": {\"$oid\": \"65a1b2c3d4e5f60718293a4b\"}");
  }

  public void testMpkExtensionIsMessagePack() throws Exception {
    VirtualFile f = myFixture.getTempDirFixture().createFile("data.mpk");
    WriteAction.runAndWait(() -> f.setBinaryContent(new byte[] {(byte) 0x91, 0x01}));
    Disposable lifetime = Disposer.newDisposable();
    try {
      assertNull(open(f, BinaryJsonFileType.MSGPACK, lifetime).loaded.result().problem());
    } finally {
      Disposer.dispose(lifetime);
    }
  }

  /** ff fe is two negative fixints and also a UTF-16LE byte-order mark; both read paths must keep it. */
  public void testLeadingBomLikeBytesAreData() throws Exception {
    byte[] data = {(byte) 0xff, (byte) 0xfe};
    VirtualFile inMemory = myFixture.getTempDirFixture().createFile("bom.msgpack");
    WriteAction.runAndWait(() -> inMemory.setBinaryContent(data));
    Path dir = Files.createTempDirectory("binaryjson-test");
    VfsRootAccess.allowRootAccess(getTestRootDisposable(), dir.toString());
    VirtualFile onDisk = LocalFileSystem.getInstance().refreshAndFindFileByNioFile(Files.write(dir.resolve("bom.msgpack"), data));
    assertNotNull(onDisk.getFileSystem().getNioPath(onDisk));
    assertNull(inMemory.getFileSystem().getNioPath(inMemory));
    try {
      for (VirtualFile f : new VirtualFile[] {inMemory, onDisk}) {
        Disposable lifetime = Disposer.newDisposable();
        try {
          ViewerPanel v = open(f, BinaryJsonFileType.MSGPACK, lifetime);
          assertEquals(f.getPath(), 2, v.loaded.result().topLevel());
          assertEquals("[\n  -1,\n  -2\n]", v.loaded.json());
        } finally {
          Disposer.dispose(lifetime);
        }
      }
    } finally {
      FileUtil.delete(dir);
    }
  }

  public void testTruncatedFileShowsWhatWasDecoded() throws Exception {
    byte[] full = Files.readAllBytes(Path.of(getTestDataPath(), "sample.bson"));
    VirtualFile f = myFixture.getTempDirFixture().createFile("broken.bson");
    WriteAction.runAndWait(() -> f.setBinaryContent(Arrays.copyOf(full, 300)));
    Disposable lifetime = Disposer.newDisposable();
    try {
      ViewerPanel v = open(f, BinaryJsonFileType.BSON, lifetime);
      assertNotNull(v.loaded.result().problem());
      assertTrue(v.loaded.json().contains("\"name\": \"Ada\""));
    } finally {
      Disposer.dispose(lifetime);
    }
  }

  /** A container over the tree's cap lists its first 10,000 children and one row for the rest; the JSON text keeps them all. */
  public void testLargeContainerListsTheFirst10000Children() {
    int n = 199_999; // with the array itself, the decoder's 200,000-item limit
    ByteBuffer b = ByteBuffer.allocate(5 + n).put((byte) 0xdd).putInt(n); // MessagePack array 32
    for (int i = 0; i < n; i++) b.put((byte) (i % 2)); // positive fixints 0 and 1
    byte[] data = b.array();
    Disposable lifetime = Disposer.newDisposable();
    try {
      ViewerPanel.Loaded loaded = ViewerPanel.load(Format.MSGPACK, new ByteArrayInputStream(data), data.length);
      assertNull(loaded.result().problem());
      assertTrue(loaded.jsonComplete());
      assertEquals(n + 2, loaded.json().split("\n").length); // "[", every item, "]"
      ViewerPanel v = new ViewerPanel(getProject(), loaded, lifetime);
      checkCapped(v, String.format("\u2026 %,d more items", n - 10_000));
      v.filter("1"); // the 99,999 ones
      checkCapped(v, String.format("\u2026 %,d more items", 99_999 - 10_000));
    } finally {
      Disposer.dispose(lifetime);
    }
  }

  private static void checkCapped(ViewerPanel v, String moreText) {
    TreeModel m = v.tree.getModel();
    Node root = (Node) m.getRoot();
    assertEquals(10_001, m.getChildCount(root));
    assertEquals(9_999, m.getIndexOfChild(root, m.getChild(root, 9_999)));
    assertEquals(-1, m.getIndexOfChild(root, root.children.get(root.children.size() - 2))); // a "1" past the cap in both views
    Object more = m.getChild(root, 10_000);
    assertTrue(m.isLeaf(more));
    assertEquals(10_000, m.getIndexOfChild(root, more));
    int row = v.tree.getRowForPath(new TreePath(new Object[] {root, more}));
    assertEquals(10_001, row);
    v.tree.setSelectionRow(1);
    assertEquals(List.of(true, true, true), actionsEnabled(v));
    v.tree.setSelectionRow(row); // not an item: selecting it shows no details and must not fail
    String text = rendered(v, more, row);
    assertTrue(text, text.startsWith(moreText));
    List<Object> state = new ArrayList<>(actionsEnabled(v)); // no copy action applies, and the row reads as its text
    state.add(more.toString());
    assertEquals(List.of(false, false, false, text), state);
  }

  private static String rendered(ViewerPanel v, Object value, int row) {
    return ((SimpleColoredComponent) v.tree.getCellRenderer()
        .getTreeCellRendererComponent(v.tree, value, true, false, true, row, false)).getCharSequence(false).toString();
  }

  /** Enabled state of each right-click action for the current selection. */
  private static List<Boolean> actionsEnabled(ViewerPanel v) {
    List<Boolean> out = new ArrayList<>();
    for (AnAction a : v.actions.getChildActionsOrStubs()) {
      AnActionEvent e = TestActionEvent.createTestEvent(a);
      a.update(e);
      out.add(e.getPresentation().isEnabled());
    }
    return out;
  }

  public void testOneChildOverTheCapIsSingular() {
    int n = 10_001;
    ByteBuffer array = ByteBuffer.allocate(3 + n).put((byte) 0xdc).putShort((short) n); // array 16 of zeros
    ByteBuffer map = ByteBuffer.allocate(3 + 3 * n).put((byte) 0xde).putShort((short) n); // map 16
    for (int i = 0; i < n; i++) map.put(new byte[] {(byte) 0xa1, 'k', 0}); // "k": 0
    assertTrue(moreRowText(array.array()), moreRowText(array.array()).startsWith("\u2026 1 more item,"));
    assertTrue(moreRowText(map.array()), moreRowText(map.array()).startsWith("\u2026 1 more entry,"));
  }

  private String moreRowText(byte[] data) {
    Disposable lifetime = Disposer.newDisposable();
    try {
      ViewerPanel v = new ViewerPanel(getProject(), ViewerPanel.load(Format.MSGPACK, new ByteArrayInputStream(data), data.length), lifetime);
      return rendered(v, v.tree.getModel().getChild(v.tree.getModel().getRoot(), 10_000), 10_001);
    } finally {
      Disposer.dispose(lifetime);
    }
  }

  /** Opening and each filter keystroke expand about 20,000 rows at most, however the items are spread over containers. */
  public void testExpandingStopsAtTheRowBudget() {
    // 20 x 9,998 rather than 9,999: with the 21 containers, 9,999 would pass the decoder's 200,000-item limit
    for (byte[] data : List.of(nested(true, 13, 15_000), nested(false, 20, 9_998))) {
      Disposable lifetime = Disposer.newDisposable();
      try {
        ViewerPanel.Loaded loaded = ViewerPanel.load(Format.MSGPACK, new ByteArrayInputStream(data), data.length);
        assertNull(loaded.result().problem());
        ViewerPanel v = new ViewerPanel(getProject(), loaded, lifetime);
        int rows = v.tree.getRowCount();
        assertTrue("open: " + rows, rows > 10_000 && rows <= 20_001); // the first container opens; budget plus the root row
        v.filter("1");
        rows = v.tree.getRowCount();
        assertTrue("filter: " + rows, rows > 10_000 && rows <= 20_001);
      } finally {
        Disposer.dispose(lifetime);
      }
    }
  }

  public void testExpandingStopsAfter400Containers() {
    byte[] data = nested(false, 5_000, 1); // thousands of small containers: every expansion is slower than the last
    Disposable lifetime = Disposer.newDisposable();
    try {
      ViewerPanel.Loaded loaded = ViewerPanel.load(Format.MSGPACK, new ByteArrayInputStream(data), data.length);
      assertNull(loaded.result().problem());
      ViewerPanel v = new ViewerPanel(getProject(), loaded, lifetime);
      int rows = v.tree.getRowCount();
      assertTrue("open: " + rows, rows > 5_000 && rows <= 5_401); // the root row, its 5,000 children, 399 one-item containers
      v.filter("0");
      rows = v.tree.getRowCount();
      assertTrue("filter: " + rows, rows > 400 && rows <= 5_401);
    } finally {
      Disposer.dispose(lifetime);
    }
  }

  /** MessagePack: a map (keys "a", "b", ...) or an array of `containers` arrays, each holding `items` numbers 0 and 1. */
  private static byte[] nested(boolean map, int containers, int items) {
    ByteArrayOutputStream out = new ByteArrayOutputStream();
    out.writeBytes(new byte[] {(byte) (map ? 0xde : 0xdc), (byte) (containers >> 8), (byte) containers}); // map 16 / array 16
    for (int c = 0; c < containers; c++) {
      if (map) out.writeBytes(new byte[] {(byte) 0xa1, (byte) ('a' + c)});
      out.writeBytes(new byte[] {(byte) 0xdc, (byte) (items >> 8), (byte) items});
      for (int i = 0; i < items; i++) out.write(i % 2);
    }
    return out.toByteArray();
  }

  /** Lays the viewer out at 1100x700 and paints it to store/renders/*.png for a visual check of the layout. */
  public void testRendersViewer() throws Exception {
    Path out = Path.of("store", "renders").toAbsolutePath();
    Files.createDirectories(out);
    render("sample.msgpack", Format.MSGPACK, out.resolve("msgpack.png"), 6);
    render("sample.cbor", Format.CBOR, out.resolve("cbor.png"), 9);
    byte[] full = Files.readAllBytes(Path.of(getTestDataPath(), "sample.bson"));
    render(Arrays.copyOf(full, 300), Format.BSON, out.resolve("bson-truncated.png"), 3);
  }

  private void render(String fixture, Format format, Path png, int selectRow) throws Exception {
    render(Files.readAllBytes(Path.of(getTestDataPath(), fixture)), format, png, selectRow);
  }

  private void render(byte[] data, Format format, Path png, int selectRow) throws Exception {
    Disposable lifetime = Disposer.newDisposable();
    try {
      ViewerPanel.Loaded loaded = ViewerPanel.load(format, new ByteArrayInputStream(data), data.length);
      ViewerPanel panel = new ViewerPanel(getProject(), loaded, lifetime);
      panel.tree.setSelectionRow(selectRow);
      panel.setSize(1100, 700);
      layout(panel);
      BufferedImage img = new BufferedImage(1100, 700, BufferedImage.TYPE_INT_RGB);
      Graphics2D g = img.createGraphics();
      panel.printAll(g);
      g.dispose();
      assertTrue(ImageIO.write(img, "png", png.toFile()));
      assertTrue(Files.size(png) > 5_000);
    } finally {
      Disposer.dispose(lifetime);
    }
  }

  private static void layout(Component c) {
    c.doLayout();
    if (c instanceof Container k) for (Component child : k.getComponents()) layout(child);
  }
}
