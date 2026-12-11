package io.github.aaronheno.binaryjson;

import com.intellij.openapi.Disposable;
import com.intellij.openapi.application.WriteAction;
import com.intellij.openapi.fileEditor.ex.FileEditorProviderManager;
import com.intellij.openapi.util.Disposer;
import com.intellij.openapi.util.io.FileUtil;
import com.intellij.openapi.vfs.LocalFileSystem;
import com.intellij.openapi.vfs.VirtualFile;
import com.intellij.openapi.vfs.newvfs.impl.VfsRootAccess;
import com.intellij.testFramework.PlatformTestUtil;
import com.intellij.testFramework.fixtures.BasePlatformTestCase;
import io.github.aaronheno.binaryjson.core.Format;
import java.awt.Component;
import java.awt.Container;
import java.awt.Graphics2D;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import javax.imageio.ImageIO;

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
