package io.github.aaronheno.binaryjson;

import com.intellij.openapi.application.ApplicationManager;
import com.intellij.openapi.application.ModalityState;
import com.intellij.openapi.fileEditor.FileEditor;
import com.intellij.openapi.fileEditor.FileEditorState;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.util.UserDataHolderBase;
import com.intellij.openapi.vfs.VirtualFile;
import com.intellij.ui.components.JBLoadingPanel;
import io.github.aaronheno.binaryjson.core.Format;
import java.awt.BorderLayout;
import java.beans.PropertyChangeListener;
import java.util.concurrent.Future;
import javax.swing.JComponent;
import org.jetbrains.annotations.NotNull;

/** Read-only editor: decodes the file on a pooled thread, then shows the viewer. */
// shortcut: the view is not refreshed when the file changes on disk (reopen it), add a VFS listener if users ask
public final class ViewerEditor extends UserDataHolderBase implements FileEditor {
  private final Project project;
  private final VirtualFile file;
  private final JBLoadingPanel panel;
  final Future<?> loading;
  /** Set on the EDT once decoding has finished. */
  ViewerPanel viewer;
  private volatile boolean disposed;

  ViewerEditor(Project project, VirtualFile file) {
    this.project = project;
    this.file = file;
    panel = new JBLoadingPanel(new BorderLayout(), this);
    panel.setLoadingText("Decoding " + file.getName() + "…");
    panel.startLoading();
    Format format = ((BinaryJsonFileType) file.getFileType()).format;
    ModalityState modality = ModalityState.current();
    loading = ApplicationManager.getApplication().executeOnPooledThread(() -> {
      ViewerPanel.Loaded loaded = ViewerPanel.load(format, file);
      ApplicationManager.getApplication().invokeLater(() -> show(loaded), modality, o -> disposed);
    });
  }

  private void show(ViewerPanel.Loaded loaded) {
    viewer = new ViewerPanel(project, loaded, this);
    panel.add(viewer, BorderLayout.CENTER);
    panel.stopLoading();
    panel.revalidate();
  }

  @Override
  public @NotNull JComponent getComponent() {
    return panel;
  }

  @Override
  public JComponent getPreferredFocusedComponent() {
    return viewer != null ? viewer.tree : panel;
  }

  @Override
  public @NotNull String getName() {
    return "Viewer";
  }

  @Override
  public void setState(@NotNull FileEditorState state) {}

  @Override
  public boolean isModified() {
    return false;
  }

  @Override
  public boolean isValid() {
    return file.isValid();
  }

  @Override
  public void addPropertyChangeListener(@NotNull PropertyChangeListener listener) {}

  @Override
  public void removePropertyChangeListener(@NotNull PropertyChangeListener listener) {}

  @Override
  public VirtualFile getFile() {
    return file;
  }

  @Override
  public void dispose() {
    disposed = true;
    loading.cancel(true);
  }
}
