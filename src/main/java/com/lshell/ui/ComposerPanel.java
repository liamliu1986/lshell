package com.lshell.ui;

import com.lshell.common.ApiException;
import com.lshell.dto.AiDtos.CompleteContext;
import com.lshell.dto.AiDtos.CompleteRequest;
import com.lshell.dto.AiDtos.CompleteResponse;
import com.lshell.ui.TerminalWorkspace.TerminalTab;

import javax.swing.AbstractAction;
import javax.swing.BorderFactory;
import javax.swing.JButton;
import javax.swing.JComponent;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.KeyStroke;
import javax.swing.SwingUtilities;
import javax.swing.SwingWorker;
import javax.swing.Timer;
import javax.swing.event.DocumentEvent;
import javax.swing.event.DocumentListener;
import java.awt.BorderLayout;
import java.awt.Color;
import java.awt.Dimension;
import java.awt.FlowLayout;
import java.awt.event.ActionEvent;
import java.awt.event.KeyEvent;
import java.util.List;

/**
 * Bottom command composer: sends commands to the active SSH tab and asks the
 * completion model (after a short debounce) for an inline ghost suffix.
 */
public class ComposerPanel extends JPanel {

    private static final int DEBOUNCE_MS = 380;

    private final AppContext context;
    private final TerminalWorkspace workspace;
    private final ToastStack toasts;

    private final GhostTextField field = new GhostTextField();
    private final JButton sendButton;
    private final JLabel hintLabel;
    private final JLabel stateLabel;
    private final Timer debounce;
    private long requestSeq;
    private boolean programmatic;
    private int historyIndex = -1;
    private String draft = "";

    public ComposerPanel(AppContext context, TerminalWorkspace workspace, ToastStack toasts) {
        super(new BorderLayout());
        this.context = context;
        this.workspace = workspace;
        this.toasts = toasts;
        setOpaque(true);
        setBackground(Theme.BG_PANEL);

        JPanel topLine = new JPanel();
        topLine.setBackground(Theme.BORDER);
        topLine.setPreferredSize(new Dimension(10, 1));
        add(topLine, BorderLayout.NORTH);

        JPanel content = Widgets.transparent(new BorderLayout(0, 6));
        content.setBorder(BorderFactory.createEmptyBorder(10, 16, 8, 16));
        add(content, BorderLayout.CENTER);

        // Input row
        JPanel row = Widgets.transparent(new BorderLayout(10, 0));

        JLabel prompt = new JLabel("$", JLabel.CENTER);
        prompt.setFont(Theme.mono(17f).deriveFont(java.awt.Font.BOLD));
        prompt.setForeground(Theme.ACCENT);
        Widgets.CardPanel promptTile = Widgets.card(new Color(0x0b1322), Theme.BORDER_STRONG, 10);
        promptTile.setLayout(new BorderLayout());
        promptTile.add(prompt, BorderLayout.CENTER);
        Dimension promptSize = new Dimension(40, 38);
        promptTile.setPreferredSize(promptSize);
        promptTile.setMinimumSize(promptSize);
        row.add(promptTile, BorderLayout.WEST);

        field.setFont(Theme.mono(13.5f));
        field.setForeground(Theme.TEXT);
        field.setCaretColor(Theme.TEXT);
        field.setDisabledTextColor(Theme.TEXT_FAINT);
        field.setPlaceholder("请先连接一台服务器…");
        field.putClientProperty(Widgets.STYLE, "arc: 10; borderWidth: 1; focusWidth: 1; innerFocusWidth: 0;"
                + " background: #0b1322; foreground: #e6edf8; borderColor: #22324c;"
                + " focusedBorderColor: #22d3ee; disabledBackground: #0a1120; disabledBorderColor: #16243a;"
                + " margin: 8, 12, 8, 44;");
        row.add(field, BorderLayout.CENTER);

        sendButton = new JButton(Icons.of("arrow-right", 17, new Color(0x04121f)));
        sendButton.setToolTipText("发送到当前终端 (Enter)");
        sendButton.setFocusable(false);
        sendButton.setCursor(java.awt.Cursor.getPredefinedCursor(java.awt.Cursor.HAND_CURSOR));
        sendButton.putClientProperty(Widgets.STYLE, "arc: 10; borderWidth: 0; focusWidth: 0; innerFocusWidth: 0;"
                + " background: #22d3ee; hoverBackground: #67e8f9; pressedBackground: #0ea5b7;"
                + " disabledBackground: #15263a; margin: 0, 0, 0, 0;");
        Dimension sendSize = new Dimension(40, 38);
        sendButton.setPreferredSize(sendSize);
        sendButton.setMinimumSize(sendSize);
        row.add(sendButton, BorderLayout.EAST);
        content.add(row, BorderLayout.CENTER);

        // Hint row
        JPanel hints = Widgets.transparent(new BorderLayout());
        hintLabel = new JLabel("Enter 发送到当前标签页 · Tab 接受 AI 补全 · ↑↓ 历史命令");
        hintLabel.setFont(Theme.ui(11.5f));
        hintLabel.setForeground(Theme.TEXT_FAINT);
        hints.add(hintLabel, BorderLayout.WEST);
        stateLabel = new JLabel("");
        stateLabel.setFont(Theme.uiBold(11.5f));
        stateLabel.setForeground(Theme.TEXT_FAINT);
        JPanel rightWrap = Widgets.transparent(new FlowLayout(FlowLayout.RIGHT, 0, 0));
        rightWrap.add(stateLabel);
        hints.add(rightWrap, BorderLayout.EAST);
        content.add(hints, BorderLayout.SOUTH);

        debounce = new Timer(DEBOUNCE_MS, e -> requestCompletion());
        debounce.setRepeats(false);

        wireField();
        wireKeys();
        setSessionAvailable(false);
    }

    private void wireField() {
        field.getDocument().addDocumentListener(new DocumentListener() {
            @Override
            public void insertUpdate(DocumentEvent e) {
                onTextChanged();
            }

            @Override
            public void removeUpdate(DocumentEvent e) {
                onTextChanged();
            }

            @Override
            public void changedUpdate(DocumentEvent e) {
                onTextChanged();
            }
        });
    }

    private void onTextChanged() {
        if (programmatic) {
            return;
        }
        historyIndex = -1;
        if (field.hasGhost()) {
            field.setGhost("");
        }
        updateStateLabel();
        debounce.stop();
        requestSeq++;
        // Do not check the caret position here: document listeners fire before
        // the caret is moved to the end after a paste. requestCompletion()
        // validates the caret when the debounce actually fires.
        if (!field.isEnabled() || field.getText().isBlank()) {
            return;
        }
        debounce.restart();
    }

    private void wireKeys() {
        field.getInputMap(JComponent.WHEN_FOCUSED).put(KeyStroke.getKeyStroke(KeyEvent.VK_TAB, 0), "lshell.accept-ghost");
        field.getActionMap().put("lshell.accept-ghost", new AbstractAction() {
            @Override
            public void actionPerformed(ActionEvent e) {
                if (field.acceptGhost()) {
                    debounce.stop();
                    requestSeq++;
                    updateStateLabel();
                } else {
                    field.transferFocus();
                }
            }
        });

        field.getInputMap(JComponent.WHEN_FOCUSED).put(KeyStroke.getKeyStroke(KeyEvent.VK_ENTER, 0), "lshell.send");
        field.getActionMap().put("lshell.send", new AbstractAction() {
            @Override
            public void actionPerformed(ActionEvent e) {
                sendCurrent();
            }
        });

        field.getInputMap(JComponent.WHEN_FOCUSED).put(KeyStroke.getKeyStroke(KeyEvent.VK_UP, 0), "lshell.history-up");
        field.getActionMap().put("lshell.history-up", new AbstractAction() {
            @Override
            public void actionPerformed(ActionEvent e) {
                navigateHistory(-1);
            }
        });
        field.getInputMap(JComponent.WHEN_FOCUSED).put(KeyStroke.getKeyStroke(KeyEvent.VK_DOWN, 0), "lshell.history-down");
        field.getActionMap().put("lshell.history-down", new AbstractAction() {
            @Override
            public void actionPerformed(ActionEvent e) {
                navigateHistory(1);
            }
        });
        sendButton.addActionListener(e -> sendCurrent());
    }

    private void navigateHistory(int direction) {
        List<String> history = workspace.recentCommands();
        if (history.isEmpty()) {
            return;
        }
        int next;
        if (direction < 0) {
            if (historyIndex == -1) {
                draft = field.getText();
                next = 0;
            } else {
                next = Math.min(history.size() - 1, historyIndex + 1);
            }
        } else {
            if (historyIndex == -1) {
                return;
            }
            next = historyIndex - 1;
        }
        historyIndex = next;
        String value;
        if (historyIndex < 0) {
            value = draft == null ? "" : draft;
            historyIndex = -1;
        } else {
            value = history.get(history.size() - 1 - historyIndex);
        }
        setFieldText(value);
        field.setCaretPosition(value.length());
        cancelPendingCompletion();
    }

    private void setFieldText(String value) {
        programmatic = true;
        try {
            field.setText(value);
        } finally {
            programmatic = false;
        }
        field.setGhost("");
        updateStateLabel();
    }

    private void cancelPendingCompletion() {
        debounce.stop();
        requestSeq++;
        field.setGhost("");
        updateStateLabel();
    }

    private boolean hasLiveSession() {
        TerminalTab tab = workspace.activeTab();
        return tab != null && tab.sessionId() != null;
    }

    private void sendCurrent() {
        if (!field.isEnabled()) {
            return;
        }
        String command = field.getText();
        if (command == null || command.isBlank()) {
            return;
        }
        TerminalTab tab = workspace.activeTab();
        if (tab == null || tab.sessionId() == null) {
            toasts.error("没有可用的 SSH 会话，请先连接一台服务器。");
            return;
        }
        try {
            tab.sendToTerminal(command);
        } catch (ApiException ex) {
            toasts.error(ex.getMessage());
            return;
        }
        workspace.recordCommand(command);
        cancelPendingCompletion();
        setFieldText("");
        historyIndex = -1;
        draft = "";
    }

    private void requestCompletion() {
        if (!field.isEnabled()) {
            return;
        }
        String input = field.getText();
        if (input == null || input.isBlank() || field.getCaretPosition() != input.length()) {
            return;
        }
        String sessionId = workspace.activeSessionId();
        if (sessionId == null) {
            return;
        }
        long seq = ++requestSeq;
        String excerpt = workspace.activeExcerpt();
        List<String> recent = workspace.recentCommands();
        CompleteRequest request = new CompleteRequest(input, input.length(), sessionId,
                new CompleteContext(excerpt, recent));
        SwingWorker<CompleteResponse, Void> worker = new SwingWorker<>() {
            @Override
            protected CompleteResponse doInBackground() {
                return context.ai.complete(request);
            }

            @Override
            protected void done() {
                if (seq != requestSeq || !field.isEnabled()) {
                    return;
                }
                String current = field.getText();
                if (!input.equals(current) || field.getCaretPosition() != current.length()) {
                    return;
                }
                try {
                    CompleteResponse response = get();
                    String suggestion = response == null || response.suggestion() == null ? "" : response.suggestion();
                    field.setGhost(suggestion);
                    updateStateLabel();
                } catch (Exception ex) {
                    // Completion is best-effort; silently skip failed suggestions.
                    field.setGhost("");
                    updateStateLabel();
                }
            }
        };
        worker.execute();
    }

    /** Enables/disables the composer and clears per-session input state. */
    public void setSessionAvailable(boolean available) {
        cancelPendingCompletion();
        field.setEnabled(available);
        sendButton.setEnabled(available);
        field.setPlaceholder(available ? "输入命令，Enter 发送到当前终端…" : "请先连接一台服务器…");
        if (!available) {
            setFieldText("");
            historyIndex = -1;
            draft = "";
        }
        hintLabel.setForeground(available ? Theme.TEXT_FAINT : new Color(0x4a5a72));
        updateStateLabel();
        field.repaint();
    }

    public void refreshAvailability() {
        boolean available = hasLiveSession();
        boolean wasEnabled = field.isEnabled();
        if (available != wasEnabled) {
            setSessionAvailable(available);
        } else if (available) {
            updateStateLabel();
        }
    }

    private void updateStateLabel() {
        if (!field.isEnabled()) {
            stateLabel.setText("未连接");
            stateLabel.setForeground(Theme.TEXT_FAINT);
            return;
        }
        if (field.hasGhost()) {
            stateLabel.setText("按 Tab 接受补全");
            stateLabel.setForeground(Theme.ACCENT);
        } else {
            stateLabel.setText("AI 智能补全");
            stateLabel.setForeground(Theme.TEXT_FAINT);
        }
    }

    public void focusInput() {
        SwingUtilities.invokeLater(field::requestFocusInWindow);
    }

    public void dispose() {
        debounce.stop();
        requestSeq++;
    }
}
