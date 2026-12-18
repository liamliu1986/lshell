package com.lshell.ui;

import com.formdev.flatlaf.FlatClientProperties;
import com.lshell.common.ApiException;
import com.lshell.dto.ProviderDtos.DiscoverResult;
import com.lshell.dto.ProviderDtos.ProviderDto;
import com.lshell.dto.ProviderDtos.ProviderRequest;
import com.lshell.dto.ProviderDtos.TestResult;
import com.lshell.model.AiProtocol;

import javax.swing.BorderFactory;
import javax.swing.Box;
import javax.swing.BoxLayout;
import javax.swing.DefaultComboBoxModel;
import javax.swing.JButton;
import javax.swing.JCheckBox;
import javax.swing.JComboBox;
import javax.swing.JComponent;
import javax.swing.JDialog;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.JPasswordField;
import javax.swing.JScrollPane;
import javax.swing.JTextArea;
import javax.swing.JTextField;
import javax.swing.KeyStroke;
import javax.swing.SwingUtilities;
import javax.swing.SwingWorker;
import java.awt.BorderLayout;
import java.awt.Color;
import java.awt.Component;
import java.awt.Dimension;
import java.awt.FlowLayout;
import java.awt.Window;
import java.awt.event.KeyEvent;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ExecutionException;

/**
 * Modal create/edit form for one AI model provider. "Test connection" and
 * "Fetch models" implicitly save the provider first (so credentials are
 * validated and stored encrypted), then call the remote API in the background.
 */
public final class ProviderDialog {

    private static final AiProtocol[] PROTOCOLS = {AiProtocol.OPENAI, AiProtocol.ANTHROPIC};
    private static final String[] PROTOCOL_LABELS = {"OpenAI 兼容接口 (/chat/completions)", "Anthropic Messages API (/messages)"};

    private record Preset(String label, AiProtocol protocol, String baseUrl) {
    }

    private static final Preset[] PRESETS = {
            new Preset("自定义 / 其他", null, null),
            new Preset("OpenAI", AiProtocol.OPENAI, "https://api.openai.com/v1"),
            new Preset("DeepSeek 深度求索", AiProtocol.OPENAI, "https://api.deepseek.com/v1"),
            new Preset("Anthropic Claude", AiProtocol.ANTHROPIC, "https://api.anthropic.com"),
            new Preset("Ollama 本地模型", AiProtocol.OPENAI, "http://localhost:11434/v1"),
            new Preset("OpenRouter", AiProtocol.OPENAI, "https://openrouter.ai/api/v1"),
            new Preset("通义千问 DashScope", AiProtocol.OPENAI, "https://dashscope.aliyuncs.com/compatible-mode/v1"),
            new Preset("智谱 GLM", AiProtocol.OPENAI, "https://open.bigmodel.cn/api/paas/v4"),
            new Preset("Moonshot Kimi", AiProtocol.OPENAI, "https://api.moonshot.cn/v1")
    };

    private ProviderDialog() {
    }

    /** Returns the saved provider, or {@code null} when the dialog was cancelled. */
    public static ProviderDto open(Component parent, AppContext context, ProviderDto existing) {
        Window owner = parent == null ? null : SwingUtilities.getWindowAncestor(parent);
        JDialog dialog = new JDialog(owner, existing == null ? "添加模型供应商" : "编辑模型供应商",
                JDialog.DEFAULT_MODALITY_TYPE);
        dialog.setResizable(false);
        dialog.setDefaultCloseOperation(JDialog.DISPOSE_ON_CLOSE);

        boolean editing = existing != null;

        JPanel root = new JPanel(new BorderLayout());
        root.setBackground(Theme.BG_PANEL);

        // ---- Header ----
        JPanel header = new JPanel(new BorderLayout(12, 0));
        header.setOpaque(false);
        header.setBorder(BorderFactory.createEmptyBorder(18, 22, 12, 22));
        Color accent = editing ? Theme.INDIGO : Theme.ACCENT;
        header.add(Widgets.iconTile(Icons.of(editing ? "edit" : "plus", 19, accent), Theme.alpha(accent, 30), 40),
                BorderLayout.WEST);
        JPanel headerTexts = new JPanel(new BorderLayout(0, 3));
        headerTexts.setOpaque(false);
        headerTexts.add(Widgets.boldLabel(editing ? "编辑模型供应商" : "添加模型供应商", 16, Theme.TEXT),
                BorderLayout.NORTH);
        headerTexts.add(Widgets.label("支持 OpenAI 兼容接口与 Anthropic 协议，API Key 加密保存在本机。",
                12, Theme.TEXT_MUTED), BorderLayout.SOUTH);
        header.add(headerTexts, BorderLayout.CENTER);
        root.add(header, BorderLayout.NORTH);

        // ---- Fields ----
        JComboBox<String> presetCombo = new JComboBox<>();
        Widgets.styleInput(presetCombo);
        for (Preset p : PRESETS) {
            presetCombo.addItem(p.label());
        }
        presetCombo.setSelectedIndex(0);

        JTextField nameField = Widgets.textField("例如：DeepSeek / 公司内部网关");
        JComboBox<String> protocolCombo = new JComboBox<>(PROTOCOL_LABELS);
        Widgets.styleInput(protocolCombo);
        JTextField baseUrlField = Widgets.textField("例如：https://api.deepseek.com/v1");
        JPasswordField keyField = Widgets.passwordField(editing && existing.hasApiKey()
                ? "已保存 API Key，留空保持不变" : "sk-…（本地模型可留空）");
        JLabel keyHint = Widgets.label("", 11, Theme.TEXT_FAINT);
        JCheckBox clearKey = new JCheckBox("清除已保存的 API Key");
        clearKey.setOpaque(false);
        clearKey.setFocusable(false);
        clearKey.setFont(Theme.ui(11.5f));
        clearKey.setForeground(Theme.TEXT_MUTED);
        clearKey.setBorder(BorderFactory.createEmptyBorder(0, 0, 0, 0));

        JTextArea modelsArea = new JTextArea(4, 24);
        modelsArea.setFont(Theme.mono(12.5f));
        modelsArea.setForeground(Theme.TEXT);
        modelsArea.setCaretColor(Theme.TEXT);
        modelsArea.setOpaque(false);
        modelsArea.setLineWrap(false);
        modelsArea.putClientProperty(FlatClientProperties.PLACEHOLDER_TEXT, "每行一个模型名称，可留空等待「获取模型」自动填充");
        JScrollPane modelsScroll = new JScrollPane(modelsArea);
        modelsScroll.setBorder(BorderFactory.createEmptyBorder());
        modelsScroll.setOpaque(false);
        modelsScroll.getViewport().setOpaque(false);
        modelsScroll.setHorizontalScrollBarPolicy(JScrollPane.HORIZONTAL_SCROLLBAR_AS_NEEDED);
        modelsScroll.setVerticalScrollBarPolicy(JScrollPane.VERTICAL_SCROLLBAR_AS_NEEDED);
        Widgets.styleScrollBar(modelsScroll.getVerticalScrollBar());
        Widgets.CardPanel modelsBox = Widgets.card(Theme.BG_INPUT, Theme.BORDER_STRONG, 12);
        modelsBox.setLayout(new BorderLayout());
        modelsBox.setBorder(BorderFactory.createEmptyBorder(5, 7, 5, 7));
        modelsBox.setPreferredSize(new Dimension(100, 116));
        modelsBox.add(modelsScroll, BorderLayout.CENTER);

        JComboBox<String> defaultModelCombo = new JComboBox<>();
        defaultModelCombo.setEditable(true);
        Widgets.styleInput(defaultModelCombo);
        defaultModelCombo.setToolTipText("默认用于对话与补全的模型，可在路由设置中修改");

        boolean[] updating = {false};

        Runnable refreshDefaultChoices = () -> {
            if (updating[0]) {
                return;
            }
            updating[0] = true;
            try {
                Object current = defaultModelCombo.isEditable()
                        ? defaultModelCombo.getEditor().getItem() : defaultModelCombo.getSelectedItem();
                String selected = current == null ? "" : current.toString().trim();
                List<String> models = parseModels(modelsArea.getText());
                DefaultComboBoxModel<String> model = new DefaultComboBoxModel<>();
                for (String m : models) {
                    model.addElement(m);
                }
                defaultModelCombo.setModel(model);
                setEditableSelection(defaultModelCombo, selected.isEmpty() && !models.isEmpty() ? models.get(0) : selected);
            } finally {
                updating[0] = false;
            }
        };
        modelsArea.getDocument().addDocumentListener(new javax.swing.event.DocumentListener() {
            @Override
            public void insertUpdate(javax.swing.event.DocumentEvent e) {
                refreshDefaultChoices.run();
            }

            @Override
            public void removeUpdate(javax.swing.event.DocumentEvent e) {
                refreshDefaultChoices.run();
            }

            @Override
            public void changedUpdate(javax.swing.event.DocumentEvent e) {
                refreshDefaultChoices.run();
            }
        });

        if (editing) {
            nameField.setText(existing.name());
            protocolCombo.setSelectedIndex(existing.protocol() == AiProtocol.ANTHROPIC ? 1 : 0);
            baseUrlField.setText(existing.baseUrl());
            modelsArea.setText(String.join("\n", existing.models()));
            updating[0] = true;
            try {
                DefaultComboBoxModel<String> model = new DefaultComboBoxModel<>();
                for (String m : existing.models()) {
                    model.addElement(m);
                }
                defaultModelCombo.setModel(model);
                setEditableSelection(defaultModelCombo,
                        existing.defaultModel() == null ? "" : existing.defaultModel());
            } finally {
                updating[0] = false;
            }
            if (existing.hasApiKey()) {
                keyHint.setText("已保存加密 API Key，留空保持不变");
                clearKey.setVisible(true);
            } else {
                keyHint.setText("尚未保存 API Key");
                clearKey.setVisible(false);
            }
            // Preselect a matching preset, otherwise keep "自定义 / 其他".
            for (int i = 1; i < PRESETS.length; i++) {
                Preset p = PRESETS[i];
                if (p.protocol() == existing.protocol() && p.baseUrl().equalsIgnoreCase(existing.baseUrl())) {
                    updating[0] = true;
                    try {
                        presetCombo.setSelectedIndex(i);
                    } finally {
                        updating[0] = false;
                    }
                    break;
                }
            }
        } else {
            keyHint.setText("API Key 将使用 AES-256-GCM 加密后保存在本机");
            refreshDefaultChoices.run();
        }

        presetCombo.addActionListener(e -> {
            if (updating[0]) {
                return;
            }
            int idx = presetCombo.getSelectedIndex();
            if (idx <= 0) {
                return;
            }
            Preset p = PRESETS[idx];
            updating[0] = true;
            try {
                protocolCombo.setSelectedIndex(p.protocol() == AiProtocol.ANTHROPIC ? 1 : 0);
                baseUrlField.setText(p.baseUrl());
                String name = nameField.getText() == null ? "" : nameField.getText().trim();
                if (name.isEmpty()) {
                    int space = p.label().indexOf(' ');
                    nameField.setText(space > 0 ? p.label().substring(0, space) : p.label());
                }
            } finally {
                updating[0] = false;
            }
        });

        JPanel form = new JPanel();
        form.setOpaque(false);
        form.setLayout(new BoxLayout(form, BoxLayout.Y_AXIS));
        form.add(fieldGroup("快速预设", presetCombo, 0, 0));
        form.add(Box.createVerticalStrut(10));
        form.add(fieldGroup("供应商名称", nameField, 0, 0));
        form.add(Box.createVerticalStrut(10));
        form.add(fieldGroup("接口协议", protocolCombo, 0, 0));
        form.add(Box.createVerticalStrut(10));
        form.add(fieldGroup("Base URL", baseUrlField, 0, 0));
        form.add(Box.createVerticalStrut(10));
        form.add(fieldGroup("API Key", keyField, 0, 6));
        JPanel keyMeta = Widgets.transparent(new BorderLayout());
        keyMeta.add(keyHint, BorderLayout.WEST);
        keyMeta.add(clearKey, BorderLayout.EAST);
        keyMeta.setAlignmentX(Component.LEFT_ALIGNMENT);
        keyMeta.setMaximumSize(new Dimension(Integer.MAX_VALUE, keyMeta.getPreferredSize().height));
        form.add(keyMeta);
        form.add(Box.createVerticalStrut(10));
        form.add(fieldGroup("模型列表（每行一个，也可用逗号分隔）", modelsBox, 0, 6));
        form.add(Box.createVerticalStrut(10));
        form.add(fieldGroup("默认模型", defaultModelCombo, 0, 0));

        JPanel formWrap = new JPanel(new BorderLayout());
        formWrap.setOpaque(false);
        formWrap.setBorder(BorderFactory.createEmptyBorder(0, 22, 6, 22));
        formWrap.add(form, BorderLayout.CENTER);

        JScrollPane formScroll = new JScrollPane(formWrap);
        formScroll.setBorder(BorderFactory.createEmptyBorder());
        formScroll.setOpaque(false);
        formScroll.getViewport().setOpaque(false);
        formScroll.setHorizontalScrollBarPolicy(JScrollPane.HORIZONTAL_SCROLLBAR_NEVER);
        formScroll.getVerticalScrollBar().setUnitIncrement(16);
        Widgets.styleScrollBar(formScroll.getVerticalScrollBar());
        formScroll.setPreferredSize(new Dimension(540, 480));
        root.add(formScroll, BorderLayout.CENTER);

        // ---- Footer ----
        JPanel footer = new JPanel(new BorderLayout(10, 0));
        footer.setOpaque(false);
        footer.setBorder(BorderFactory.createEmptyBorder(8, 22, 16, 22));

        JLabel status = Widgets.label("", 12, Theme.TEXT_MUTED);
        footer.add(status, BorderLayout.CENTER);

        JPanel buttons = new JPanel(new FlowLayout(FlowLayout.RIGHT, 8, 0));
        buttons.setOpaque(false);
        JButton testBtn = Widgets.secondaryButton("测试连接", null);
        JButton discoverBtn = Widgets.secondaryButton("获取模型", null);
        JButton cancel = Widgets.secondaryButton("取消", null);
        JButton save = Widgets.primaryButton(editing ? "保存修改" : "保存供应商",
                Icons.of("check", 15, new Color(0x04121f)));
        testBtn.setToolTipText("保存当前配置并请求模型列表接口，验证地址与 API Key 是否可用");
        discoverBtn.setToolTipText("保存当前配置并从服务端拉取可用模型，合并到模型列表");
        buttons.add(testBtn);
        buttons.add(discoverBtn);
        buttons.add(cancel);
        buttons.add(save);
        footer.add(buttons, BorderLayout.EAST);
        root.add(footer, BorderLayout.SOUTH);

        final String[] currentId = {editing ? existing.id() : null};
        final boolean[] busy = {false};
        ProviderDto[] result = {null};
        final ProviderDto[] lastSaved = {null};

        Runnable setBusy = () -> {
            boolean b = busy[0];
            testBtn.setEnabled(!b);
            discoverBtn.setEnabled(!b);
            save.setEnabled(!b);
            cancel.setEnabled(!b);
        };

        // Snapshot form values on the EDT; the worker only talks to services.
        java.util.function.Supplier<ProviderRequest> requestBuilder = () -> {
            List<String> models = parseModels(modelsArea.getText());
            String defaultModel = selectedText(defaultModelCombo);
            String typedKey = new String(keyField.getPassword());
            String apiKey;
            if (clearKey.isVisible() && clearKey.isSelected()) {
                apiKey = "";
            } else if (!typedKey.isEmpty()) {
                apiKey = typedKey;
            } else {
                apiKey = null;
            }
            AiProtocol protocol = PROTOCOLS[Math.max(0, protocolCombo.getSelectedIndex())];
            return new ProviderRequest(
                    nameField.getText(),
                    protocol,
                    baseUrlField.getText(),
                    apiKey,
                    models,
                    defaultModel.isEmpty() ? null : defaultModel);
        };

        java.util.function.BiConsumer<ProviderDto, String> reflectSaved = (saved, message) -> {
            currentId[0] = saved.id();
            lastSaved[0] = saved;
            keyField.setText("");
            clearKey.setSelected(false);
            clearKey.setVisible(saved.hasApiKey());
            keyField.putClientProperty(FlatClientProperties.PLACEHOLDER_TEXT,
                    saved.hasApiKey() ? "已保存 API Key，留空保持不变" : "sk-…（本地模型可留空）");
            keyHint.setText(saved.hasApiKey() ? "已保存加密 API Key，留空保持不变" : "尚未保存 API Key");
            updating[0] = true;
            try {
                modelsArea.setText(String.join("\n", saved.models()));
                DefaultComboBoxModel<String> model = new DefaultComboBoxModel<>();
                for (String m : saved.models()) {
                    model.addElement(m);
                }
                defaultModelCombo.setModel(model);
                setEditableSelection(defaultModelCombo, saved.defaultModel() == null ? "" : saved.defaultModel());
            } finally {
                updating[0] = false;
            }
            if (message != null) {
                status.setText(message);
            }
        };

        testBtn.addActionListener(e -> {
            if (busy[0]) {
                return;
            }
            busy[0] = true;
            setBusy.run();
            status.setForeground(Theme.TEXT_MUTED);
            status.setText("正在保存并测试连接…");
            final String idAtStart = currentId[0];
            final ProviderRequest request = requestBuilder.get();
            SwingWorker<Object[], Void> worker = new SwingWorker<>() {
                @Override
                protected Object[] doInBackground() {
                    ProviderDto saved = idAtStart == null
                            ? context.providers.create(request)
                            : context.providers.update(idAtStart, request);
                    try {
                        TestResult test = context.providers.test(saved.id());
                        return new Object[]{saved, test, null};
                    } catch (Exception ex) {
                        return new Object[]{saved, null, ex};
                    }
                }

                @Override
                protected void done() {
                    busy[0] = false;
                    setBusy.run();
                    try {
                        Object[] out = get();
                        ProviderDto saved = (ProviderDto) out[0];
                        TestResult test = (TestResult) out[1];
                        Exception failure = (Exception) out[2];
                        reflectSaved.accept(saved, null);
                        if (failure != null) {
                            status.setForeground(Theme.RED);
                            status.setText("测试失败：" + errorMessage(failure));
                        } else {
                            status.setForeground(Theme.GREEN);
                            status.setText(test.message() + "（" + test.latencyMs() + " ms）");
                        }
                    } catch (Exception ex) {
                        status.setForeground(Theme.RED);
                        status.setText("测试失败：" + errorMessage(ex));
                    }
                }
            };
            worker.execute();
        });

        discoverBtn.addActionListener(e -> {
            if (busy[0]) {
                return;
            }
            busy[0] = true;
            setBusy.run();
            status.setForeground(Theme.TEXT_MUTED);
            status.setText("正在保存并拉取模型列表…");
            final String idAtStart = currentId[0];
            final ProviderRequest request = requestBuilder.get();
            SwingWorker<Object[], Void> worker = new SwingWorker<>() {
                @Override
                protected Object[] doInBackground() {
                    ProviderDto saved = idAtStart == null
                            ? context.providers.create(request)
                            : context.providers.update(idAtStart, request);
                    try {
                        DiscoverResult discovered = context.providers.discoverModels(saved.id());
                        ProviderDto refreshed = context.providers.list().stream()
                                .filter(p -> p.id().equals(saved.id())).findFirst().orElse(saved);
                        return new Object[]{refreshed, discovered, null};
                    } catch (Exception ex) {
                        return new Object[]{saved, null, ex};
                    }
                }

                @Override
                protected void done() {
                    busy[0] = false;
                    setBusy.run();
                    try {
                        Object[] out = get();
                        ProviderDto saved = (ProviderDto) out[0];
                        DiscoverResult discovered = (DiscoverResult) out[1];
                        Exception failure = (Exception) out[2];
                        reflectSaved.accept(saved, null);
                        if (failure != null) {
                            status.setForeground(Theme.RED);
                            status.setText("获取模型失败：" + errorMessage(failure));
                        } else {
                            boolean gotAny = discovered.models() != null && !discovered.models().isEmpty();
                            status.setForeground(gotAny ? Theme.GREEN : Theme.AMBER);
                            status.setText(discovered.message() == null ? "已更新模型列表" : discovered.message());
                        }
                    } catch (Exception ex) {
                        status.setForeground(Theme.RED);
                        status.setText("获取模型失败：" + errorMessage(ex));
                    }
                }
            };
            worker.execute();
        });

        save.addActionListener(e -> {
            if (busy[0]) {
                return;
            }
            if (nameField.getText() == null || nameField.getText().isBlank()) {
                showError(status, "请填写供应商名称。", nameField);
                return;
            }
            if (baseUrlField.getText() == null || baseUrlField.getText().isBlank()) {
                showError(status, "请填写 Base URL，例如 https://api.openai.com/v1。", baseUrlField);
                return;
            }
            busy[0] = true;
            setBusy.run();
            status.setForeground(Theme.TEXT_MUTED);
            status.setText("正在保存…");
            final String idAtStart = currentId[0];
            final ProviderRequest request = requestBuilder.get();
            SwingWorker<ProviderDto, Void> worker = new SwingWorker<>() {
                @Override
                protected ProviderDto doInBackground() {
                    return idAtStart == null
                            ? context.providers.create(request)
                            : context.providers.update(idAtStart, request);
                }

                @Override
                protected void done() {
                    busy[0] = false;
                    setBusy.run();
                    try {
                        ProviderDto saved = get();
                        result[0] = saved;
                        dialog.dispose();
                    } catch (Exception ex) {
                        status.setForeground(Theme.RED);
                        status.setText(errorMessage(ex));
                    }
                }
            };
            worker.execute();
        });

        cancel.addActionListener(e -> dialog.dispose());
        dialog.getRootPane().setDefaultButton(save);
        dialog.getRootPane().registerKeyboardAction(e -> {
                    if (!busy[0]) {
                        dialog.dispose();
                    }
                },
                KeyStroke.getKeyStroke(KeyEvent.VK_ESCAPE, 0), JComponent.WHEN_IN_FOCUSED_WINDOW);
        dialog.setContentPane(root);
        dialog.pack();
        if (dialog.getWidth() < 620) {
            dialog.setSize(620, dialog.getHeight());
        }
        dialog.setLocationRelativeTo(parent);
        SwingUtilities.invokeLater(nameField::requestFocusInWindow);
        dialog.setVisible(true);
        // If the user tested/saved but then closed via ✕, return the last saved provider so callers refresh.
        return result[0] != null ? result[0] : lastSaved[0];
    }

    // ---- Helpers ---------------------------------------------------------------------------

    private static JPanel fieldGroup(String label, JComponent field, int padTop, int padBottom) {
        JPanel group = new JPanel(new BorderLayout(0, 5));
        group.setOpaque(false);
        if (padTop > 0 || padBottom > 0) {
            group.setBorder(BorderFactory.createEmptyBorder(padTop, 0, padBottom, 0));
        }
        group.add(Widgets.boldLabel(label, 12, Theme.TEXT_SOFT), BorderLayout.NORTH);
        group.add(field, BorderLayout.CENTER);
        group.setAlignmentX(Component.LEFT_ALIGNMENT);
        Dimension pref = group.getPreferredSize();
        group.setMaximumSize(new Dimension(Integer.MAX_VALUE, pref.height + (field instanceof JScrollPane ? 0 : 0)));
        return group;
    }

    private static void showError(JLabel status, String message, JComponent focus) {
        status.setForeground(Theme.RED);
        status.setText(message);
        if (focus != null) {
            focus.requestFocusInWindow();
        }
    }

    static List<String> parseModels(String text) {
        Set<String> models = new LinkedHashSet<>();
        if (text != null) {
            for (String token : text.split("[\\n,，]+")) {
                String trimmed = token.trim();
                if (!trimmed.isEmpty()) {
                    models.add(trimmed);
                }
            }
        }
        return new ArrayList<>(models);
    }

    static String selectedText(JComboBox<String> combo) {
        Object item = combo.isEditable() ? combo.getEditor().getItem() : combo.getSelectedItem();
        return item == null ? "" : item.toString().trim();
    }

    static void setEditableSelection(JComboBox<String> combo, String value) {
        if (combo.isEditable()) {
            combo.getEditor().setItem(value == null ? "" : value);
            combo.setSelectedItem(value == null ? "" : value);
        } else {
            combo.setSelectedItem(value);
        }
    }

    static void setComboItems(JComboBox<String> combo, List<String> items, String selected) {
        DefaultComboBoxModel<String> model = new DefaultComboBoxModel<>();
        for (String item : items) {
            model.addElement(item);
        }
        combo.setModel(model);
        if (combo.isEditable()) {
            setEditableSelection(combo, selected == null ? "" : selected);
        } else if (selected != null && items.contains(selected)) {
            combo.setSelectedItem(selected);
        } else if (!items.isEmpty()) {
            combo.setSelectedIndex(0);
        }
    }

    static String errorMessage(Throwable ex) {
        Throwable current = ex;
        if (current instanceof ExecutionException && current.getCause() != null) {
            current = current.getCause();
        }
        while (!(current instanceof ApiException) && current.getCause() != null && current.getCause() != current) {
            current = current.getCause();
        }
        String message = current.getMessage();
        if (message == null || message.isBlank()) {
            message = current.getClass().getSimpleName();
        }
        return message;
    }
}
