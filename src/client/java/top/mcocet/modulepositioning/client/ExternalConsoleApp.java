package top.mcocet.modulepositioning.client;

import javax.swing.*;
import javax.swing.border.TitledBorder;
import javax.swing.table.DefaultTableModel;
import java.awt.*;
import java.awt.event.ActionEvent;
import java.io.*;
import java.net.Socket;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.*;
import java.util.List;

/**
 * 外部控制台应用程序
 * 作为独立进程运行，显示模组信息控制台窗口
 * 通过 Socket 与 Minecraft 主进程实时通信
 */
public class ExternalConsoleApp {

    private static Path gameDir;
    private static Path configPath;
    private static int socketPort;

    public static void main(String[] args) {
        if (args.length < 3) {
            System.err.println("用法: ExternalConsoleApp <gameDir> <configPath> <socketPort>");
            System.exit(1);
        }

        gameDir = Paths.get(args[0]);
        configPath = Paths.get(args[1]);
        socketPort = Integer.parseInt(args[2]);

        // 设置外观
        try {
            UIManager.setLookAndFeel(UIManager.getSystemLookAndFeelClassName());
        } catch (Exception ignored) {}

        SwingUtilities.invokeLater(() -> {
            ConsoleFrame frame = new ConsoleFrame();
            frame.setVisible(true);
        });
    }

    /**
     * 发送命令到主进程并获取响应（使用 UTF-8 编码避免中文乱码）
     */
    private static String sendCommand(String command) {
        try (Socket socket = new Socket("127.0.0.1", socketPort);
             PrintWriter out = new PrintWriter(new OutputStreamWriter(socket.getOutputStream(), "UTF-8"), true);
             BufferedReader in = new BufferedReader(new InputStreamReader(socket.getInputStream(), "UTF-8"))) {

            out.println(command);

            StringBuilder response = new StringBuilder();
            String line;
            while ((line = in.readLine()) != null) {
                if (line.equals("<<END>>")) break; // 响应结束标记
                response.append(line).append("\n");
            }
            return response.toString().trim();

        } catch (IOException e) {
            System.err.println("Socket 通信错误: " + e.getMessage());
            return null;
        }
    }

    /**
     * 控制台窗口
     */
    static class ConsoleFrame extends JFrame {
        private final JTextField modIdField;
        private final JTextArea infoArea;
        private final JTable modListTable;
        private final DefaultTableModel modListModel;
        private final JTextArea classArea;
        private final JTextArea resourceArea;
        private final JLabel statusLabel;
        private final JTextArea logArea;

        public ConsoleFrame() {
            setTitle("ModulePositioning - Mod 控制台 (外部进程)");
            setSize(1100, 850);
            setLocationRelativeTo(null);
            setDefaultCloseOperation(JFrame.EXIT_ON_CLOSE);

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

            // 顶部控制栏
            JPanel topPanel = new JPanel(new FlowLayout(FlowLayout.LEFT, 8, 5));
            topPanel.setBorder(new TitledBorder("目标模组"));

            topPanel.add(new JLabel("Mod ID:"));
            modIdField = new JTextField("mod-id", 18);
            topPanel.add(modIdField);

            JButton queryBtn = new JButton("查询模组");
            queryBtn.addActionListener(this::onQueryMod);
            topPanel.add(queryBtn);

            JButton refreshListBtn = new JButton("刷新列表");
            refreshListBtn.addActionListener(this::onRefreshList);
            topPanel.add(refreshListBtn);

            JButton dumpBtn = new JButton("Dump JAR");
            dumpBtn.addActionListener(this::onDumpJar);
            topPanel.add(dumpBtn);

            JButton dumpClassBtn = new JButton("Dump Class");
            dumpClassBtn.setToolTipText("从JVM内存中转储类字节码（适用于NESTED模组）");
            dumpClassBtn.addActionListener(this::onDumpClass);
            topPanel.add(dumpClassBtn);

            JButton stackBtn = new JButton("查看堆栈");
            stackBtn.addActionListener(this::onViewStack);
            topPanel.add(stackBtn);

            JButton nativeBtn = new JButton("JNI扫描");
            nativeBtn.setToolTipText("扫描模组的native方法和原生库文件");
            nativeBtn.addActionListener(this::onNativeScan);
            topPanel.add(nativeBtn);

            // 中部标签页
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

            // 底部状态栏 + 日志区域
            JPanel bottomPanel = new JPanel(new BorderLayout());
            
            // 状态栏
            JPanel statusPanel = new JPanel(new BorderLayout());
            statusLabel = new JLabel("就绪 - 双击模组列表可快速查询");
            statusPanel.add(statusLabel, BorderLayout.WEST);
            
            // 日志区域
            logArea = new JTextArea(6, 0);
            logArea.setEditable(false);
            logArea.setFont(monoFont);
            logArea.setLineWrap(true);
            JScrollPane logScroll = new JScrollPane(logArea);
            logScroll.setBorder(BorderFactory.createTitledBorder("运行日志"));
            
            bottomPanel.add(statusPanel, BorderLayout.NORTH);
            bottomPanel.add(logScroll, BorderLayout.CENTER);

            mainPanel.add(topPanel, BorderLayout.NORTH);
            mainPanel.add(tabbedPane, BorderLayout.CENTER);
            mainPanel.add(bottomPanel, BorderLayout.SOUTH);

            setContentPane(mainPanel);

            // 初始加载模组列表
            log("控制台已启动");
            log("游戏目录: " + gameDir);
            log("Socket 端口: " + socketPort);
            onRefreshList(null);
        }

        /**
         * 添加日志记录（带时间戳）
         */
        private void log(String message) {
            String timestamp = java.time.LocalTime.now().toString().substring(0, 8);
            String line = "[" + timestamp + "] " + message + "\n";
            logArea.append(line);
            logArea.setCaretPosition(logArea.getDocument().getLength());
        }

        private void onQueryMod(ActionEvent e) {
            String modId = modIdField.getText().trim();
            if (modId.isEmpty()) {
                setStatus("错误: Mod ID 不能为空");
                log("错误: Mod ID 为空");
                return;
            }

            setStatus("正在查询: " + modId + "...");
            log("开始查询模组: " + modId);

            String result = sendCommand("QUERY|" + modId);
            if (result != null && !result.startsWith("ERROR|")) {
                infoArea.setText(result);
                setStatus("已加载模组: " + modId);
                log("查询成功: " + modId);
            } else {
                infoArea.setText("查询失败，请检查模组是否已加载\n\n" + (result != null ? result : "无响应"));
                setStatus("查询失败");
                log("查询失败: " + modId + " - " + (result != null ? result : "无响应"));
            }
        }

        private void onRefreshList(ActionEvent e) {
            setStatus("正在刷新模组列表...");
            log("正在刷新模组列表...");
            String result = sendCommand("LIST");
            if (result != null && !result.startsWith("ERROR|")) {
                parseModList(result);
                setStatus("模组列表已刷新，共 " + modListModel.getRowCount() + " 个模组");
                log("模组列表刷新完成，共 " + modListModel.getRowCount() + " 个模组");
            } else {
                setStatus("刷新失败");
                log("模组列表刷新失败 - " + (result != null ? result : "无响应"));
            }
        }

        private void onDumpJar(ActionEvent e) {
            String modId = modIdField.getText().trim();
            if (modId.isEmpty()) {
                setStatus("错误: Mod ID 不能为空");
                log("错误: Dump JAR 时 Mod ID 为空");
                return;
            }
            setStatus("正在转储 JAR: " + modId + "...");
            log("开始转储 JAR: " + modId);
            String result = sendCommand("DUMP|" + modId);
            if (result != null && result.startsWith("OK|")) {
                setStatus(result.substring(3));
                log("转储完成: " + result.substring(3));
            } else {
                setStatus("转储失败");
                log("转储失败: " + modId + " - " + (result != null ? result : "无响应"));
            }
        }

        private void onDumpClass(ActionEvent e) {
            String modId = modIdField.getText().trim();
            if (modId.isEmpty()) {
                setStatus("错误: Mod ID 不能为空");
                log("错误: Dump Class 时 Mod ID 为空");
                return;
            }
            setStatus("正在转储类字节码: " + modId + "...");
            log("开始从 JVM 内存转储类字节码: " + modId);
            String result = sendCommand("DUMP_CLASS|" + modId);
            if (result != null && result.startsWith("OK|")) {
                setStatus(result.substring(3));
                log("类字节码转储完成: " + result.substring(3));
            } else {
                setStatus("类字节码转储失败");
                log("类字节码转储失败: " + modId + " - " + (result != null ? result : "无响应"));
            }
        }

        private void onNativeScan(ActionEvent e) {
            String modId = modIdField.getText().trim();
            if (modId.isEmpty()) {
                setStatus("错误: Mod ID 不能为空");
                log("错误: JNI 扫描时 Mod ID 为空");
                return;
            }
            setStatus("正在扫描 JNI: " + modId + "...");
            log("开始扫描 JNI: " + modId);
            String result = sendCommand("NATIVE_SCAN|" + modId);
            if (result != null && !result.startsWith("ERROR|")) {
                infoArea.setText(result);
                setStatus("JNI 扫描完成: " + modId);
                log("JNI 扫描完成: " + modId);
            } else {
                infoArea.setText("JNI 扫描失败\n\n" + (result != null ? result : "无响应"));
                setStatus("JNI 扫描失败");
                log("JNI 扫描失败: " + modId + " - " + (result != null ? result : "无响应"));
            }
        }

        private void onViewStack(ActionEvent e) {
            log("正在获取线程堆栈...");
            String result = sendCommand("STACK");
            if (result != null && !result.startsWith("ERROR|")) {
                infoArea.setText(result);
                setStatus("已显示线程堆栈");
                log("线程堆栈获取完成");
            } else {
                infoArea.setText("获取堆栈失败\n\n" + (result != null ? result : "无响应"));
                setStatus("获取堆栈失败");
                log("线程堆栈获取失败 - " + (result != null ? result : "无响应"));
            }
        }

        private void parseModList(String data) {
            modListModel.setRowCount(0);
            String[] lines = data.split("\\n");
            int i = 1;
            for (String line : lines) {
                String[] parts = line.split("\\|");
                if (parts.length >= 4) {
                    modListModel.addRow(new Object[]{i++, parts[0], parts[1], parts[2], parts[3]});
                }
            }
            log("解析模组列表: " + (i - 1) + " 个模组");
        }

        private void setStatus(String text) {
            statusLabel.setText(text);
        }
    }
}
