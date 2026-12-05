package io.github.jsonhandle;

import com.intellij.openapi.project.Project;
import com.intellij.openapi.ui.DialogWrapper;
import com.intellij.ui.components.JBLabel;
import com.intellij.ui.components.JBScrollPane;
import com.intellij.ui.components.JBTextArea;
import com.intellij.util.ui.JBUI;

import javax.swing.JComponent;
import javax.swing.JPanel;
import javax.swing.SwingWorker;
import java.awt.BorderLayout;
import java.io.IOException;
import java.util.concurrent.ExecutionException;

final class CurlDialog extends DialogWrapper {
    private final JBTextArea input = new JBTextArea(10, 58);
    private final JBLabel status = new JBLabel("Paste a cURL command (bash). A JSON response replaces the current input.");
    private SwingWorker<CurlRequest.Response, Void> worker;
    private CurlRequest request;
    private CurlRequest.Response response;

    CurlDialog(Project project) {
        super(project);
        setTitle("Send cURL Request");
        setOKButtonText("Send");
        input.getAccessibleContext().setAccessibleName("cURL command");
        init();
    }

    @Override
    protected JComponent createCenterPanel() {
        var content = new JPanel(new BorderLayout(0, JBUI.scale(6)));
        content.add(new JBScrollPane(input), BorderLayout.CENTER);
        content.add(status, BorderLayout.SOUTH);
        return content;
    }

    @Override
    public JComponent getPreferredFocusedComponent() {
        return input;
    }

    CurlRequest.Response response() {
        return response;
    }

    @Override
    protected void doOKAction() {
        if (worker != null) {
            return;
        }
        CurlRequest pending;
        try {
            pending = new CurlRequest(CurlCommand.requestArguments(input.getText()));
        } catch (IllegalArgumentException error) {
            status.setText(error.getMessage());
            return;
        }
        request = pending;
        input.setEditable(false);
        setOKActionEnabled(false);
        status.setText("Sending request…");
        worker = new SwingWorker<>() {
            @Override
            protected CurlRequest.Response doInBackground() throws IOException, InterruptedException {
                return pending.send();
            }

            @Override
            protected void done() {
                if (isCancelled()) {
                    return;
                }
                worker = null;
                request = null;
                try {
                    response = get();
                    setOKActionEnabled(true);
                    CurlDialog.super.doOKAction();
                } catch (ExecutionException error) {
                    showFailure(error.getCause() instanceof IOException failure
                        ? failure.getMessage() : "The request could not be completed.");
                } catch (InterruptedException error) {
                    Thread.currentThread().interrupt();
                    showFailure("The request was interrupted.");
                }
            }
        };
        worker.execute();
    }

    private void showFailure(String message) {
        status.setText(message);
        input.setEditable(true);
        setOKActionEnabled(true);
    }

    @Override
    protected void dispose() {
        if (worker != null) {
            worker.cancel(true);
            request.cancel();
        }
        super.dispose();
    }
}
