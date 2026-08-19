package top.mcocet.modulepositioning.client;

import net.fabricmc.loader.api.FabricLoader;
import net.fabricmc.loader.api.ModContainer;

import javax.swing.*;
import javax.swing.border.TitledBorder;
import javax.swing.table.DefaultTableModel;
import java.awt.*;
import java.awt.event.ActionEvent;
import java.awt.event.KeyEvent;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentLinkedQueue;

/**
 * Mod 控制台窗口
 * 提供图形化界面查看和管理模组信息
 */
public class ModConsoleFrame extends JFrame {

    private final JTextField modIdField;
    private final JTextArea infoArea;
    private final JTable modListTable;
    private final DefaultTableModel modListModel;
    private final JTextArea classArea;
    private final JTextArea resourceArea;
    private final JLabel statusLabel;

    private final ConcurrentLinkedQueue<Runnable> mainThreadTasks;
    private final Path gameDir;

    public ModConsoleFrame(ConcurrentLinkedQueue<Runnable> mainThreadTasks, Path gameDir) {
        this.mainThreadTasks = mainThreadTasks;
        this.gameDir = gameDir;

        setTitle("ModulePositioning - Mod 控制台");
        setSize(1000, 750);
        setLocationRelativeTo(null);
        setDefaultCloseOperation(JFrame.HIDE_ON_CLOSE);

        // 设置全局字体
        Font monoFont = new Font(Font.MONOSPACED, Font.PLAIN, 12);
        Font uiFont = new Font("Microsoft YaHei", Font.PLAIN, 12);
        UIManager.put("Label.font", uiFont);
        UIManager.put("Button.font", uiFont);
        UIManager.put("TextField.font", monoFont);
        UIManager.put("TextArea.font", monoFont);
        UIManager.put("Table.font", monoFont);
        UIManager.put("TableHeader.font", uiFont);

        JPanel mainPanel = new JPanel(new BorderLayout(8, 8));
        mainPanel.setBorder(BorderFactory.createEmptyBorder(10, 10, 10, 10));

        // ========== 顶部控制栏 ==========
        JPanel topPanel = new JPanel(new FlowLayout(FlowLayout.LEFT, 8, 5));
        topPanel.setBorder(new TitledBorder("目标模组"));

        topPanel.add(new JLabel("Mod ID:"));
        modIdField = new JTextField("mod-id", 18);
        topPanel.add(modIdField);

        JButton queryBtn = new JButton("查询模组");
        queryBtn.setMnemonic(KeyEvent.VK_Q);
        queryBtn.addActionListener(this::onQueryMod);
        topPanel.add(queryBtn);

        JButton refreshListBtn = new JButton("刷新列表");
        refreshListBtn.addActionListener(this::onRefreshList);
        topPanel.add(refreshListBtn);

        JButton dumpBtn = new JButton("Dump JAR");
        dumpBtn.addActionListener(this::onDumpJar);
        topPanel.add(dumpBtn);

        JButton stackBtn = new JButton("查看堆栈");
        stackBtn.addActionListener(this::onViewStack);
        topPanel.add(stackBtn);

        // ========== 中部标签页 ==========
        JTabbedPane tabbedPane = new JTabbedPane();

        // Tab 1: 模组详细信息
        infoArea = new JTextArea();
        infoArea.setEditable(false);
        infoArea.setLineWrap(true);
        tabbedPane.addTab("模组信息", new JScrollPane(infoArea));

        // Tab 2: 所有模组列表
        String[] modColumns = {"#", "Mod ID", "版本", "名称", "类型"};
        modListModel = new DefaultTableModel(modColumns, 0) {
            @Override public boolean isCellEditable(int row, int column) { return false; }
        };
        modListTable = new JTable(modListModel);
        modListTable.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
        modListTable.getColumnModel().getColumn(0).setPreferredWidth(40);
        modListTable.getColumnModel().getColumn(1).setPreferredWidth(150);
        modListTable.getColumnModel().getColumn(2).setPreferredWidth(100);
        modListTable.getColumnModel().getColumn(3).setPreferredWidth(250);
        modListTable.getColumnModel().getColumn(4).setPreferredWidth(80);
        // 双击行自动填充 Mod ID 并查询
        modListTable.addMouseListener(new java.awt.event.MouseAdapter() {
            @Override
            public void mouseClicked(java.awt.event.MouseEvent e) {
                if (e.getClickCount() == 2) {
                    int row = modListTable.getSelectedRow();
                    if (row >= 0) {
                        String id = (String) modListModel.getValueAt(row, 1);
                        modIdField.setText(id);
                        onQueryMod(null);
                    }
                }
            }
        });
        tabbedPane.addTab("所有模组", new JScrollPane(modListTable));

        // Tab 3: 类文件列表
        classArea = new JTextArea();
        classArea.setEditable(false);
        tabbedPane.addTab("类文件", new JScrollPane(classArea));

        // Tab 4: 资源文件列表
        resourceArea = new JTextArea();
        resourceArea.setEditable(false);
        tabbedPane.addTab("资源文件", new JScrollPane(resourceArea));

        // ========== 底部状态栏 ==========
        JPanel bottomPanel = new JPanel(new BorderLayout());
        statusLabel = new JLabel("就绪 - 双击模组列表可快速查询");
        bottomPanel.add(statusLabel, BorderLayout.WEST);

        mainPanel.add(topPanel, BorderLayout.NORTH);
        mainPanel.add(tabbedPane, BorderLayout.CENTER);
        mainPanel.add(bottomPanel, BorderLayout.SOUTH);

        setContentPane(mainPanel);

        // 初始加载模组列表
        onRefreshList(null);
    }

    // ==================== 事件处理 ====================

    private void onQueryMod(ActionEvent e) {
        String modId = modIdField.getText().trim();
        if (modId.isEmpty()) {
            setStatus("错误: Mod ID 不能为空");
            return;
        }

        setStatus("正在查询: " + modId + "...");

        runOnMainThread(() -> {
            Optional<ModInspector.ModInfo> modOpt = ModInspector.getModById(modId);
            SwingUtilities.invokeLater(() -> {
                if (modOpt.isPresent()) {
                    displayModDetail(modOpt.get());
                    setStatus("已加载模组: " + modId);
                } else {
                    infoArea.setText("未找到模组: " + modId + "\n\n提示: 在\"所有模组\"标签页查看已加载的模组列表");
                    classArea.setText("");
                    resourceArea.setText("");
                    setStatus("未找到模组: " + modId);
                }
            });
        });
    }

    private void onRefreshList(ActionEvent e) {
        setStatus("正在刷新模组列表...");
        runOnMainThread(() -> {
            List<ModInspector.ModInfo> mods = ModInspector.getAllMods();
            SwingUtilities.invokeLater(() -> {
                modListModel.setRowCount(0);
                int i = 1;
                for (ModInspector.ModInfo mod : mods) {
                    modListModel.addRow(new Object[]{
                        i++,
                        mod.getId(),
                        mod.getVersion(),
                        mod.getName(),
                        mod.isNested() ? "NESTED" : "NORMAL"
                    });
                }
                setStatus("模组列表已刷新，共 " + mods.size() + " 个模组");
            });
        });
    }

    private void onDumpJar(ActionEvent e) {
        String modId = modIdField.getText().trim();
        if (modId.isEmpty()) {
            setStatus("错误: Mod ID 不能为空");
            return;
        }

        setStatus("正在转储 JAR...");
        runOnMainThread(() -> {
            Optional<ModContainer> modOpt = FabricLoader.getInstance().getModContainer(modId);
            SwingUtilities.invokeLater(() -> {
                if (modOpt.isPresent()) {
                    try {
                        Path destJar = gameDir.resolve(modId + "-dump.jar");
                        JarDumper.dumpModJar(modOpt.get(), destJar);
                        setStatus("JAR 已转储到: " + destJar);
                    } catch (Exception ex) {
                        setStatus("转储失败: " + ex.getMessage());
                    }
                } else {
                    setStatus("未找到模组: " + modId);
                }
            });
        });
    }

    private void onViewStack(ActionEvent e) {
        StringBuilder sb = new StringBuilder();
        sb.append("========== 线程堆栈信息 ==========\n\n");
        Map<Thread, StackTraceElement[]> stacks = Thread.getAllStackTraces();
        for (Map.Entry<Thread, StackTraceElement[]> entry : stacks.entrySet()) {
            Thread t = entry.getKey();
            sb.append("\"").append(t.getName()).append("\" ");
            sb.append("(ID: ").append(t.getId()).append(", ");
            sb.append("状态: ").append(t.getState()).append(")\n");
            for (StackTraceElement el : entry.getValue()) {
                sb.append("    at ").append(el.toString()).append("\n");
            }
            sb.append("\n");
        }
        infoArea.setText(sb.toString());
        setStatus("已显示线程堆栈");
    }

    // ==================== 显示方法 ====================

    private void displayModDetail(ModInspector.ModInfo mod) {
        StringBuilder sb = new StringBuilder();

        // 基本信息
        sb.append("========== 基本信息 ==========\n");
        sb.append("模组ID: ").append(mod.getId()).append("\n");
        sb.append("名称: ").append(mod.getName()).append("\n");
        sb.append("版本: ").append(mod.getVersion()).append("\n");
        sb.append("描述: ").append(mod.getDescription()).append("\n");
        sb.append("类型: ").append(mod.isNested() ? "NESTED (内嵌)" : "NORMAL").append("\n\n");

        // 物理路径
        sb.append("========== 物理路径 ==========\n");
        List<String> paths = ModInspector.getModPhysicalPaths(mod.getContainer());
        for (String p : paths) {
            sb.append(p).append("\n");
        }
        sb.append("\n");

        // 主类 / Entrypoints
        sb.append("========== 主类 / Entrypoints ==========\n");
        List<String> mainClasses = ModInspector.getModMainClasses(mod.getContainer());
        for (String cls : mainClasses) {
            sb.append(cls).append("\n");
        }
        sb.append("\n");

        // 作者
        sb.append("========== 作者 ==========\n");
        mod.getMetadata().getAuthors().forEach(a -> sb.append("  - ").append(a.getName()).append("\n"));
        sb.append("\n");

        // 依赖
        sb.append("========== 依赖 ==========\n");
        List<String> deps = ModInspector.getModDependencies(mod.getContainer());
        if (deps.isEmpty()) {
            sb.append("(无)\n");
        } else {
            deps.forEach(d -> sb.append("  - ").append(d).append("\n"));
        }
        sb.append("\n");

        // 许可证
        sb.append("========== 许可证 ==========\n");
        sb.append(String.join(", ", mod.getMetadata().getLicense())).append("\n");

        infoArea.setText(sb.toString());

        // 类文件列表
        List<String> classes = ModInspector.getModClasses(mod.getContainer());
        classArea.setText("共 " + classes.size() + " 个类文件\n\n" + String.join("\n", classes));

        // 资源文件列表
        List<String> resources = ModInspector.getModResources(mod.getContainer());
        resourceArea.setText("共 " + resources.size() + " 个资源文件\n\n" + String.join("\n", resources));
    }

    private void setStatus(String text) {
        statusLabel.setText(text);
    }

    private void runOnMainThread(Runnable task) {
        mainThreadTasks.offer(task);
    }
}
