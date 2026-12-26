package com.metatrace.client;

import com.metatrace.client.engine.MetadataEngine;
import com.metatrace.client.model.ClientModels.*;
import static com.metatrace.client.model.ClientModels.*;
import com.metatrace.client.net.ApiClient;
import com.metatrace.client.net.LocalStore;
import javafx.animation.Interpolator;
import javafx.animation.KeyFrame;
import javafx.animation.KeyValue;
import javafx.animation.ScaleTransition;
import javafx.animation.Timeline;
import javafx.application.Application;
import javafx.css.PseudoClass;
import javafx.util.Duration;
import javafx.application.Platform;
import javafx.concurrent.Task;
import javafx.geometry.Insets;
import javafx.geometry.Pos;
import javafx.scene.Group;
import javafx.scene.Node;
import javafx.scene.Scene;
import javafx.scene.control.*;
import javafx.scene.input.TransferMode;
import javafx.scene.layout.*;
import javafx.scene.paint.Color;
import javafx.scene.shape.SVGPath;
import javafx.stage.DirectoryChooser;
import javafx.stage.FileChooser;
import javafx.stage.Modality;
import javafx.stage.Stage;

import java.awt.Desktop;
import java.io.File;
import java.io.IOException;
import java.net.URI;
import java.nio.file.*;
import java.time.Instant;
import java.util.*;

public class MetaTraceApp extends Application {

    private static final boolean REDUCE_MOTION = Boolean.getBoolean("metatrace.reduceMotion");
    private static final Interpolator EASE = Interpolator.SPLINE(.2, .75, .22, 1);
    private static final PseudoClass DROP_TARGET = PseudoClass.getPseudoClass("drop-target");

    private static final class QueueItem {
        final String id = UUID.randomUUID().toString();
        final String name;
        final String format;
        final String sizeText;
        final Path source; // null means demo sample
        ScanResult scan;
        CleanResult clean;
        String errorMessage;
        boolean skipped;
        final Set<String> selectedKeys = new LinkedHashSet<>();

        QueueItem(String name, String format, String sizeText, Path source) {
            this.name = name;
            this.format = format;
            this.sizeText = sizeText;
            this.source = source;
        }

        String statusLabel() {
            if (errorMessage != null) return skipped ? "已跳过" : "失败";
            if (clean != null) return "CLEANED".equals(clean.cleanOutcome()) ? "已清理" : "部分清理";
            if (scan == null) return "待检测";
            return scan.entries().isEmpty() ? "未命中" : "已检测";
        }

        String currentRisk() {
            if (errorMessage != null) return "NONE";
            if (clean != null) return clean.afterScan().highestRisk();
            if (scan == null) return "PENDING";
            return scan.highestRisk();
        }
    }

    private final LocalStore store = new LocalStore();
    private final ApiClient api = new ApiClient(store.loadServerUrl());

    private final List<QueueItem> queue = new ArrayList<>();
    private final List<QueuedSyncItem> syncQueue = new ArrayList<>();
    private QueueItem selected;

    private RuleSet activeRules = RuleSet.builtInDefault();
    private boolean localOnlyMode = true; // explicit offline mode until user logs in
    private boolean showPlaintext = false;
    private Path customOutputDir = null;
    private String lastSyncNotice = "仅本机离线模式（不上传摘要）";

    private Stage stage;
    private StackPane homeView;
    private HBox workspaceView;

    // Topbar controls
    private Label rulePill;
    private Button syncQueueBtn;
    private Label accountPill;
    private Button authBtn;

    // Left column
    private TextField searchField;
    private ComboBox<String> riskFilter;
    private ComboBox<String> formatFilter;
    private ComboBox<String> statusFilter;
    private VBox queueRows;
    private VBox leftCol;
    private Label queueSummaryLabel;

    // Center column
    private VBox centerPane;

    // Right column
    private VBox rightPane;
    private ProgressBar progressBar;
    private Label progressLabel;
    private Button cancelJobBtn;

    private BatchRunner batch = new BatchRunner();
    private Button pauseJobBtn;
    private Button themeToggleBtn;
    private boolean darkMode;
    private boolean paused;
    private volatile boolean busy = false;

    @Override
    public void start(Stage primaryStage) {
        this.stage = primaryStage;
        this.darkMode = store.isDarkTheme();

        // Top Bar
        HBox topBar = buildTopBar();

        // Welcome Drop Zone
        homeView = buildWelcomeView();

        // 3-Column Workspace
        workspaceView = buildWorkspaceView();

        StackPane centerStack = new StackPane(homeView, workspaceView);
        HBox footer = buildFooter();

        BorderPane root = new BorderPane(centerStack, topBar, null, footer, null);

        setupDragAndDrop(root);

        Scene scene = new Scene(root, 1280, 800);
        applyTheme(scene);

        stage.setScene(scene);
        var iconSettings = new javafx.scene.SnapshotParameters();
        iconSettings.setFill(Color.TRANSPARENT);
        iconSettings.setTransform(javafx.scene.transform.Transform.scale(3, 3));
        iconSettings.setViewport(new javafx.geometry.Rectangle2D(0, 0, 120, 120));
        stage.getIcons().add(brandMark().snapshot(iconSettings, null));
        stage.setMinWidth(1080);
        stage.setMinHeight(720);
        stage.setTitle("MetaTrace · 文件元数据清理与风险监测客户端");
        stage.setOnCloseRequest(e -> {
            if (!busy) return;
            e.consume();
            if (dialog("任务正在进行", "是否取消后续文件？请在当前文件处理结束后再退出。", true)) {
                batch.cancel();
            }
        });
        refreshAll();
        stage.show();

        // Prompt login modal cleanly on startup (with 1-click "仅本机离线使用")
        Platform.runLater(this::showLoginDialog);
    }

    // Geometry matches web/src/assets/metatrace.svg, rendered natively at display scale.
    private Group brandMark() {
        return new Group(
            svg("M1 34 8 8Q9 4 13 5L21 21 17 31 11 19 7 34Z", "#2754df"),
            svg("M13 5 21 21 17 31 11 19Z", "#1539ac"),
            svg("M13 23 17 31 29 16 33 34H40L34 11Q33 7 29 8L17 23 14 17Z", "#3979ff"),
            svg("M21 0Q22 6 28 7 22 8 21 14 20 8 14 7 20 6 21 0Z", "#00bcae")
        );
    }

    private HBox buildTopBar() {
        Group logo = brandMark();
        logo.setScaleX(0.62);
        logo.setScaleY(0.62);
        StackPane logoWrap = new StackPane(logo);
        logoWrap.setPrefSize(26, 26);
        logoWrap.setMinSize(26, 26);
        logoWrap.setMaxSize(26, 26);

        Label brand = lbl("MetaTrace", "brand");
        Label zh = lbl("净迹桌面端", "brand-badge");

        rulePill = lbl("规则 v1 (本机)", "pill");
        rulePill.getStyleClass().add("pill-blue");
        Button refreshRuleBtn = btn("同步规则", "ghost", this::syncRulesFromServer);
        refreshRuleBtn.getStyleClass().add("btn-sm");

        syncQueueBtn = btn("同步队列 (0)", "ghost", this::showSyncQueueDialog);
        syncQueueBtn.getStyleClass().add("btn-sm");

        Button openWebBtn = btn("管理平台", "ghost", this::openWebPortal);
        openWebBtn.getStyleClass().add("btn-sm");

        themeToggleBtn = btn(darkMode ? "☀ 浅色" : "☾ 暗黑", "ghost", this::toggleTheme);
        themeToggleBtn.getStyleClass().add("btn-sm");

        accountPill = lbl("仅本机离线", "pill");
        accountPill.getStyleClass().add("pill-muted");

        authBtn = btn("登录平台", "primary", this::handleAuthButton);
        authBtn.getStyleClass().add("btn-sm");

        HBox actions = hbox(2, refreshRuleBtn, syncQueueBtn, openWebBtn, themeToggleBtn);
        actions.getStyleClass().add("action-rail");
        HBox bar = hbox(10, logoWrap, brand, zh, spacer(), rulePill, actions, accountPill, authBtn);
        bar.getStyleClass().add("topbar");
        return bar;
    }

    private void applyTheme(Scene scene) {
        if (scene == null) return;
        String path = darkMode ? "/theme-dark.css" : "/theme.css";
        scene.getStylesheets().setAll(Objects.requireNonNull(getClass().getResource(path)).toExternalForm());
    }

    private void toggleTheme() {
        darkMode = !darkMode;
        store.saveDarkTheme(darkMode);
        if (themeToggleBtn != null) themeToggleBtn.setText(darkMode ? "☀ 浅色" : "☾ 暗黑");
        applyTheme(stage.getScene());
    }

    private StackPane buildWelcomeView() {
        Button pickFiles = btn("选择文件", "primary", this::chooseFiles);
        pickFiles.setPrefWidth(190);
        Button pickFolder = btn("选择文件夹", "button", this::chooseFolder);
        pickFolder.setPrefWidth(170);
        Button loadDemo = btn("加载演示样本", "ghost", this::loadDemoSamples);

        HBox actions = hbox(12, pickFiles, pickFolder);
        actions.setAlignment(Pos.CENTER);

        HBox formats = hbox(6);
        for (String type : List.of("DOCX", "XLSX", "PPTX", "PDF", "JPEG", "PNG")) {
            formats.getChildren().add(lbl(type, "format-chip"));
        }
        formats.setAlignment(Pos.CENTER);

        Group emblem = brandMark();
        emblem.setScaleX(1.05);
        emblem.setScaleY(1.05);
        StackPane emblemWrap = new StackPane(emblem);
        emblemWrap.setPrefSize(52, 52);
        emblemWrap.setMinSize(52, 52);
        emblemWrap.setMaxSize(52, 52);
        emblemWrap.getStyleClass().add("emblem-chip");

        Label privacyPill = pill("原件绝不出本机 · 清除前后真实复检", "pill-green");
        VBox zone = new VBox(14,
            emblemWrap,
            privacyPill,
            lbl("将文档或照片拖放到此处", "heading"),
            lbl("批量检查隐藏的作者、设备与位置信息，复检通过后另存 _clean 副本，原件保持不变。", "soft"),
            actions,
            formats,
            lbl("支持多文件并发处理 · 单个文件上限 100 MiB", "muted"),
            loadDemo
        );
        zone.setAlignment(Pos.CENTER);
        zone.setMaxWidth(820);
        zone.getStyleClass().add("zone");

        HBox features = new HBox(14,
            welcomeFeatureCard("真实元数据解析", "支持 Office 属性流、PDF Info/XMP、JPEG EXIF/GPS，默认隐私遮罩", "feature-blue"),
            welcomeFeatureCard("非破坏性复检", "先写临时文件并重新解析复检，确认清除后原子另存 _clean 副本", "feature-green"),
            welcomeFeatureCard("脱敏摘要同步", "登录后实时同步策略与清理记录，断网按账号隔离排队一键补传", "feature-purple")
        );
        features.setAlignment(Pos.CENTER);
        features.setMaxWidth(820);

        VBox content = new VBox(18, zone, features);
        content.setAlignment(Pos.CENTER);
        content.setMaxWidth(840);

        StackPane wrap = new StackPane(content);
        wrap.setPadding(new Insets(24, 48, 24, 48));
        return wrap;
    }

    private VBox welcomeFeatureCard(String titleText, String descText, String toneClass) {
        Label t = lbl(titleText, "section-title");
        Label d = lbl(descText, "muted");
        d.setWrapText(true);
        VBox card = new VBox(5, t, d);
        card.getStyleClass().addAll("feature-card", toneClass);
        HBox.setHgrow(card, Priority.ALWAYS);
        card.setPrefWidth(260);
        return card;
    }

    private HBox buildWorkspaceView() {
        // 1. Left Column: File Queue
        Button addFileBtn = btn("＋ 文件", "primary", this::chooseFiles);
        addFileBtn.getStyleClass().add("btn-sm");
        Button addDirBtn = btn("文件夹", "button", this::chooseFolder);
        addDirBtn.getStyleClass().add("btn-sm");
        Button scanAllBtn = btn("全部检测", "button", this::scanAllPending);
        scanAllBtn.getStyleClass().add("btn-sm");

        HBox leftTop = hbox(8, lbl("文件队列", "title"), spacer(), addFileBtn, addDirBtn);

        searchField = new TextField();
        searchField.setPromptText("搜索文件名");
        searchField.setAccessibleText("搜索文件名");
        searchField.textProperty().addListener((o, a, b) -> refreshAll());
        HBox.setHgrow(searchField, Priority.ALWAYS);

        riskFilter = new ComboBox<>();
        riskFilter.getItems().addAll("全部风险", "高风险", "中风险", "低风险", "未命中", "待检测");
        riskFilter.getSelectionModel().selectFirst();
        riskFilter.setPrefWidth(104);
        formatFilter = new ComboBox<>();
        formatFilter.getItems().addAll("全部格式", "DOCX", "XLSX", "PPTX", "PDF", "JPEG", "PNG");
        statusFilter = new ComboBox<>();
        statusFilter.getItems().addAll("全部状态", "待检测", "已检测", "未命中", "已清理", "部分清理", "已跳过", "失败");
        for (ComboBox<String> field : List.of(riskFilter, formatFilter, statusFilter)) {
            field.getSelectionModel().selectFirst();
            field.setAccessibleText(field.getValue());
            field.setMaxWidth(Double.MAX_VALUE);
            field.setOnAction(e -> refreshAll());
            HBox.setHgrow(field, Priority.ALWAYS);
        }

        searchField.setMinWidth(64);
        riskFilter.setMinWidth(110);
        Button erase = btn("×", "clear-search", () -> {
            searchField.clear();
            searchField.requestFocus();
        });
        erase.setAccessibleText("清空搜索");
        erase.visibleProperty().bind(searchField.textProperty().isNotEmpty());
        searchField.setOnKeyPressed(e -> {
            if (e.getCode() == javafx.scene.input.KeyCode.ESCAPE && !searchField.getText().isEmpty()) {
                searchField.clear();
                e.consume();
            }
        });
        StackPane search = new StackPane(searchField, erase);
        search.getStyleClass().add("queue-search");
        StackPane.setAlignment(erase, Pos.CENTER_RIGHT);
        StackPane.setMargin(erase, new Insets(0, 6, 0, 0));
        HBox.setHgrow(search, Priority.ALWAYS);
        HBox filterBar = hbox(8, search, riskFilter);

        queueRows = new VBox(8);
        ScrollPane queueScroll = new ScrollPane(queueRows);
        queueScroll.setFitToWidth(true);
        VBox.setVgrow(queueScroll, Priority.ALWAYS);

        queueSummaryLabel = lbl("", "muted");
        Button clearQueueBtn = btn("清空", "ghost", this::clearQueue);
        clearQueueBtn.getStyleClass().add("btn-sm");

        scanAllBtn.setMaxWidth(Double.MAX_VALUE);
        HBox.setHgrow(scanAllBtn, Priority.ALWAYS);
        Button reset = btn("重置筛选", "ghost", () -> {
            resetFilters();
            refreshAll();
        });
        reset.getStyleClass().add("btn-sm");
        reset.disableProperty().bind(searchField.textProperty().isEmpty()
            .and(riskFilter.getSelectionModel().selectedIndexProperty().isEqualTo(0))
            .and(formatFilter.getSelectionModel().selectedIndexProperty().isEqualTo(0))
            .and(statusFilter.getSelectionModel().selectedIndexProperty().isEqualTo(0)));
        VBox leftBottom = new VBox(8, hbox(4, queueSummaryLabel, spacer(), reset), hbox(8, scanAllBtn, clearQueueBtn));

        leftCol = new VBox(12, leftTop, filterBar, hbox(8, formatFilter, statusFilter), queueScroll, leftBottom);
        leftCol.getStyleClass().add("panel");
        leftCol.setPrefWidth(320);
        leftCol.setMinWidth(300);
        leftCol.setMaxWidth(340);

        // 2. Center Column: Metadata Detail & Before/After Comparison
        centerPane = new VBox(12);
        centerPane.getStyleClass().add("panel");
        HBox.setHgrow(centerPane, Priority.ALWAYS);

        // 3. Right Column: Risk Analysis, Output Dir, Actions, Sync Status
        progressBar = new ProgressBar(0);
        progressBar.setMaxWidth(Double.MAX_VALUE);
        progressBar.setVisible(false);
        progressBar.setManaged(false);
        progressLabel = lbl("", "muted");
        progressLabel.setVisible(false);
        progressLabel.setManaged(false);
        progressLabel.setWrapText(true);
        pauseJobBtn = btn("暂停", "button", () -> {
            paused = !paused;
            batch.pause(paused);
            pauseJobBtn.setText(paused ? "继续" : "暂停");
        });
        pauseJobBtn.getStyleClass().add("btn-sm");
        cancelJobBtn = btn("取消后续", "danger", () -> {
            batch.cancel();
            pauseJobBtn.setDisable(true);
            cancelJobBtn.setDisable(true);
        });
        cancelJobBtn.getStyleClass().add("btn-sm");
        cancelJobBtn.setMaxWidth(Double.MAX_VALUE);
        cancelJobBtn.setVisible(false);
        cancelJobBtn.setManaged(false);

        rightPane = new VBox(12);
        rightPane.getStyleClass().add("panel");
        rightPane.setPrefWidth(300);
        rightPane.setMinWidth(285);
        rightPane.setMaxWidth(320);

        HBox body = new HBox(16, leftCol, centerPane, rightPane);
        body.setPadding(new Insets(18, 22, 16, 22));
        return body;
    }

    private HBox buildFooter() {
        String jpegMode = MetadataEngine.resolveExifToolBinary() != null ? "ExifTool 引擎就绪" : "内置纯 Java EXIF/XMP 引擎";
        String osName = LocalStore.isWindows() ? "Windows" : LocalStore.isMac() ? "macOS" : "Linux";
        HBox footer = hbox(10,
            svg("M0 4 A4 4 0 1 1 8 4 A4 4 0 1 1 0 4", "#3858ce"),
            lbl("原文件与元数据原值仅保留在本机 · 平台仅接收脱敏聚合统计", "muted"),
            spacer(),
            lbl(osName + " · " + jpegMode + " · DOCX / XLSX / PPTX / PDF / JPEG / PNG", "muted")
        );
        footer.getStyleClass().add("footer");
        return footer;
    }

    // ==================== Refresh UI ====================

    private void refreshAll() {
        updateHeaderStatus();
        boolean empty = queue.isEmpty();
        boolean viewChanged = homeView.isVisible() != empty;
        homeView.setVisible(empty);
        homeView.setManaged(empty);
        workspaceView.setVisible(!empty);
        workspaceView.setManaged(!empty);
        if (empty) {
            showPlaintext = false;
            queueRows.getChildren().clear();
            centerPane.getChildren().clear();
            rightPane.getChildren().clear();
        } else {
            refreshQueueList();
            refreshCenterPane();
            refreshRightPane();
        }
        if (viewChanged) reveal(empty ? homeView : workspaceView);
    }

    private void updateHeaderStatus() {
        String src = localOnlyMode ? "本机默认" : "已同步";
        rulePill.setText("规则 v" + activeRules.versionNumber() + " · " + src);
        rulePill.getStyleClass().removeAll("pill-blue", "pill-green", "pill-muted");
        rulePill.getStyleClass().add(localOnlyMode ? "pill-muted" : "pill-blue");

        long pending = syncQueue.stream().filter(i -> !"SYNCED".equals(i.status())).count();
        syncQueueBtn.setText(pending > 0 ? "待同步 (" + pending + ")" : "同步记录 (" + syncQueue.size() + ")");

        if (api.isLoggedIn()) {
            UserInfo u = api.getCurrentUser();
            accountPill.setText(u.displayName() + " · " + u.roleName());
            accountPill.getStyleClass().removeAll("pill-muted", "pill-green", "pill-purple");
            accountPill.getStyleClass().add("ADMIN".equals(u.roleCode()) ? "pill-purple" : "pill-green");
            authBtn.setText("切换 / 退出");
            authBtn.getStyleClass().removeAll("primary");
        } else {
            accountPill.setText("仅本机离线");
            accountPill.getStyleClass().removeAll("pill-green", "pill-purple");
            accountPill.getStyleClass().add("pill-muted");
            authBtn.setText("登录平台");
            if (!authBtn.getStyleClass().contains("primary")) authBtn.getStyleClass().add("primary");
        }
    }

    private void refreshQueueList() {
        String kw = searchField.getText() == null ? "" : searchField.getText().trim().toLowerCase(Locale.ROOT);
        String rf = riskFilter.getValue();

        List<QueueItem> visible = queue.stream()
            .filter(i -> formatFilter.getSelectionModel().getSelectedIndex() <= 0 || i.format.equals(formatFilter.getValue()))
            .filter(i -> statusFilter.getSelectionModel().getSelectedIndex() <= 0 || i.statusLabel().equals(statusFilter.getValue()))
            .filter(i -> kw.isEmpty() || i.name.toLowerCase(Locale.ROOT).contains(kw))
            .filter(i -> {
                if (rf == null || "全部风险".equals(rf)) return true;
                if ("待检测".equals(rf)) return i.scan == null && i.errorMessage == null;
                return i.scan != null && i.errorMessage == null && rf.equals(riskZh(i.currentRisk()));
            })
            .toList();

        if (!visible.contains(selected)) {
            showPlaintext = false;
            selected = visible.isEmpty() ? null : visible.getFirst();
        }

        long waiting = queue.stream().filter(i -> i.scan == null && i.errorMessage == null).count();
        long high = queue.stream().filter(i -> "HIGH".equals(i.currentRisk())).count();
        queueSummaryLabel.setText("共 " + queue.size() + " 项 · 待检 " + waiting + " · 高风险 " + high);

        queueRows.getChildren().clear();
        if (visible.isEmpty()) {
            queueRows.getChildren().add(lbl("没有匹配的文件", "muted"));
            return;
        }

        for (QueueItem item : visible) {
            Label ext = lbl(item.format, "ext-badge");
            ext.getStyleClass().add("ext-" + item.format);

            Label name = lbl(item.name, "bold");
            name.setMaxWidth(172);
            name.setTooltip(new Tooltip(item.source != null ? item.source.toString() : item.name + " (演示样本)"));

            Label sub = lbl(item.sizeText + " · " + item.statusLabel(), "muted");
            VBox meta = new VBox(3, name, sub);
            HBox.setHgrow(meta, Priority.ALWAYS);

            meta.setMinWidth(0);
            Label badge = makeRiskBadge(item);
            badge.setMinWidth(Region.USE_PREF_SIZE);

            Button del = btn("×", "ghost", () -> {
                queue.remove(item);
                if (selected == item) selected = null;
                refreshAll();
            });
            del.setAccessibleText("移除 " + item.name);
            del.setPadding(new Insets(2, 6, 2, 6));

            del.setMinWidth(Region.USE_PREF_SIZE);
            HBox row = hbox(6, ext, meta, badge, del);
            row.getStyleClass().add(item == selected ? "file-row-selected" : "file-row");
            row.setOnMouseClicked(e -> {
                if (selected == item) return;
                showPlaintext = false;
                selected = item;
                refreshQueueList();
                refreshCenterPane();
                refreshRightPane();
                reveal(centerPane);
            });
            queueRows.getChildren().add(row);
        }
    }

    private Label makeRiskBadge(QueueItem item) {
        if (item.errorMessage != null) {
            Label l = lbl(item.skipped ? "跳过" : "失败", "pill");
            l.getStyleClass().add("pill-red");
            return l;
        }
        if (item.scan == null) {
            Label l = lbl("待检测", "pill");
            l.getStyleClass().add("pill-muted");
            return l;
        }
        if (item.clean != null && "CLEANED".equals(item.clean.cleanOutcome())) {
            Label l = lbl("已清除", "pill");
            l.getStyleClass().add("pill-green");
            return l;
        }
        return riskPill(item.currentRisk());
    }

    private void refreshCenterPane() {
        centerPane.getChildren().clear();
        QueueItem item = selected;
        if (item == null) {
            centerPane.getChildren().add(lbl("请在左侧选择一个文件查看元数据详情", "muted"));
            return;
        }

        // File header bar
        Label title = lbl(item.name, "filename");
        title.setWrapText(true);
        Label fmtPill = lbl(item.format, "pill");
        fmtPill.getStyleClass().add("pill-muted");
        Label srcLabel = lbl(item.source == null ? "演示样本（不写入磁盘）" : item.source.getParent().toString(), "muted");
        srcLabel.setMaxWidth(420);

        Button maskBtn = btn(showPlaintext ? "隐藏明文 (遮罩)" : "显示本地明文", "button", () -> {
            showPlaintext = !showPlaintext;
            refreshCenterPane();
        });
        maskBtn.getStyleClass().add("btn-sm");

        Button rescanBtn = btn("重新检测", "button", () -> {
            if (item.source != null) scanItems(List.of(item));
            else dialog("提示", "演示样本为内置样例数据，导入本机文件即可进行真实解析与复检。", false);
        });
        rescanBtn.getStyleClass().add("btn-sm");

        HBox header = hbox(10, title, fmtPill, spacer(), maskBtn, rescanBtn);
        centerPane.getChildren().addAll(header, srcLabel, new Separator());

        // Error state
        if (item.errorMessage != null) {
            VBox errBox = new VBox(6, lbl("文件处理受限", "bold"), lbl(item.errorMessage, "soft"));
            errBox.getStyleClass().add("banner-err");
            centerPane.getChildren().add(errBox);
            return;
        }

        // Pending scan state
        if (item.scan == null) {
            VBox waitBox = new VBox(12,
                lbl("尚未检测该文件的元数据", "title"),
                lbl("点击下方按钮立即在本机解析文件头、属性流与 XMP/EXIF 元数据（当前使用规则 v" + activeRules.versionNumber() + "）。", "soft"),
                btn("立即开始检测", "primary", () -> scanItems(List.of(item)))
            );
            waitBox.setAlignment(Pos.CENTER_LEFT);
            waitBox.getStyleClass().add("subcard");
            centerPane.getChildren().add(waitBox);
            return;
        }

        // Disabled rules warning (spec 4.1)
        if (!item.scan.disabledRuleLabels().isEmpty()) {
            Label w = lbl("提示：当前规则 v" + item.scan.ruleVersionNumber() + " 已停用字段（未纳入检测）：" + String.join("、", item.scan.disabledRuleLabels()), "muted");
            w.setWrapText(true);
            centerPane.getChildren().add(w);
        }

        // Clean result summary banner (Before / After verified!)
        if (item.clean != null) {
            long cleaned = item.clean.cleanedCount();
            long kept = item.clean.keptCount();
            long total = item.clean.diffs().size();
            Label sumTxt = lbl(
                String.format("复检完成：共检出 %d 项元数据，已彻底清除 %d 项，保留 %d 项。", total, cleaned, kept),
                "bold"
            );
            Label outTxt = lbl(
                item.clean.outputPath() != null ? "输出副本：" + item.clean.outputPath() : "模拟清理结果（未写入磁盘）",
                "muted"
            );
            outTxt.setWrapText(true);

            HBox bannerRow = hbox(10, new VBox(4, sumTxt, outTxt), spacer());
            if (item.clean.outputPath() != null) {
                Button certBtn = btn("导出合规凭证", "button", () -> exportLocalCertificate(item));
                certBtn.getStyleClass().add("btn-sm");
                Button revealBtn = btn(LocalStore.isWindows() ? "在资源管理器中显示" : "在访达中显示", "button",
                    () -> LocalStore.revealInFileManager(item.clean.outputPath()));
                revealBtn.getStyleClass().add("btn-sm");
                bannerRow.getChildren().addAll(certBtn, revealBtn);
            }
            bannerRow.getStyleClass().add(kept == 0 ? "banner-ok" : "banner-warn");
            centerPane.getChildren().add(bannerRow);
        }

        // No metadata found
        if (item.scan.entries().isEmpty()) {
            VBox cleanBox = new VBox(6,
                lbl("✓ 未检出当前规则覆盖的风险元数据", "bold"),
                lbl("文件级属性清洁。外发前建议另行确认正文、批注与嵌入对象内容。", "soft")
            );
            cleanBox.getStyleClass().add("banner-ok");
            centerPane.getChildren().add(cleanBox);
            return;
        }

        // Selection toolbar
        int totalFields = item.scan.entries().size();
        Label selInfo = lbl("已选 " + item.selectedKeys.size() + " / " + totalFields + " 项", "pill");
        selInfo.getStyleClass().add("pill-blue");

        Button selAllBtn = btn("全选", "ghost", () -> {
            item.scan.entries().forEach(e -> item.selectedKeys.add(e.fieldKey()));
            refreshCenterPane();
            refreshRightPane();
        });
        selAllBtn.getStyleClass().add("btn-sm");
        Button invertBtn = btn("反选", "ghost", () -> {
            for (MetadataEntry e : item.scan.entries()) {
                if (item.selectedKeys.contains(e.fieldKey())) item.selectedKeys.remove(e.fieldKey());
                else item.selectedKeys.add(e.fieldKey());
            }
            refreshCenterPane();
            refreshRightPane();
        });
        invertBtn.getStyleClass().add("btn-sm");

        HBox choices = hbox(2, selAllBtn, invertBtn);
        choices.getStyleClass().add("choice-group");
        Label displayMode = lbl(showPlaintext ? "明文显示" : "原值已隐藏", "muted");
        centerPane.getChildren().add(hbox(8, selInfo, displayMode, spacer(), choices));

        // Table Header: Checkbox | 字段 & 位置 | 风险 | 清除前 | 清除后 | 状态
        HBox tableHead = buildMetaRowLayout(
            lbl("清理", "muted"),
            lbl("元数据字段 / 存储位置", "muted"),
            lbl("风险等级", "muted"),
            lbl("清除前原值", "muted"),
            lbl("清除后值", "muted"),
            lbl("状态", "muted")
        );
        tableHead.getStyleClass().add("meta-header");

        VBox tableBody = new VBox(0);
        if (item.clean != null) {
            for (DiffEntry d : item.clean.diffs()) {
                CheckBox cb = new CheckBox();
                cb.setSelected(item.selectedKeys.contains(d.fieldKey()));
                cb.setOnAction(e -> {
                    if (cb.isSelected()) item.selectedKeys.add(d.fieldKey());
                    else item.selectedKeys.remove(d.fieldKey());
                    selInfo.setText("已选 " + item.selectedKeys.size() + " / " + totalFields + " 项");
                    refreshRightPane();
                });

                VBox fieldBox = fieldBox(d.fieldLabel(), d.locations());
                Label beforeVal = lbl(showPlaintext ? d.beforeRaw() : d.beforeMasked(), "soft");
                beforeVal.setWrapText(true);
                beforeVal.setTooltip(new Tooltip(showPlaintext ? d.beforeRaw() : "点击右上角「显示本地明文」查看完整值"));

                String afterDisplay = "CLEANED".equals(d.state()) ? "—" : (showPlaintext ? d.afterRaw() : d.afterMasked());
                Label afterVal = lbl(afterDisplay, "CLEANED".equals(d.state()) ? "muted" : "soft");
                afterVal.setWrapText(true);

                Label stPill = switch (d.state()) {
                    case "CLEANED" -> pill("✓ 已清除", "pill-green");
                    case "RESIDUAL" -> pill("⚠ 残留", "pill-red");
                    default -> pill("保留", "pill-amber");
                };

                HBox row = buildMetaRowLayout(cb, fieldBox, riskPill(d.riskLevel()), beforeVal, afterVal, stPill);
                row.getStyleClass().add("CLEANED".equals(d.state()) ? "meta-row-cleaned" : "meta-row");
                tableBody.getChildren().add(row);
            }
        } else {
            for (MetadataEntry e : item.scan.entries()) {
                CheckBox cb = new CheckBox();
                cb.setSelected(item.selectedKeys.contains(e.fieldKey()));
                cb.setOnAction(ev -> {
                    if (cb.isSelected()) item.selectedKeys.add(e.fieldKey());
                    else item.selectedKeys.remove(e.fieldKey());
                    refreshCenterPane();
                    refreshRightPane();
                });

                VBox fieldBox = fieldBox(e.fieldLabel(), e.locations());
                Label beforeVal = lbl(showPlaintext ? e.rawValue() : e.maskedValue(), "soft");
                beforeVal.setWrapText(true);
                beforeVal.setTooltip(new Tooltip(showPlaintext ? e.rawValue() : "点击「显示本地明文」查看真实内容"));

                boolean willRemove = item.selectedKeys.contains(e.fieldKey());
                Label afterPreview = lbl(willRemove ? "将清除" : "保留原值", "muted");
                Label stPill = pill(willRemove ? "待清除" : "保留", willRemove ? "pill-blue" : "pill-muted");

                HBox row = buildMetaRowLayout(cb, fieldBox, riskPill(e.riskLevel()), beforeVal, afterPreview, stPill);
                row.getStyleClass().add("meta-row");
                tableBody.getChildren().add(row);
            }
        }

        ScrollPane tableScroll = new ScrollPane(tableBody);
        tableScroll.setFitToWidth(true);
        VBox.setVgrow(tableScroll, Priority.ALWAYS);

        VBox tableWrap = new VBox(0, tableHead, tableScroll);
        VBox.setVgrow(tableWrap, Priority.ALWAYS);
        centerPane.getChildren().add(tableWrap);
    }

    private VBox fieldBox(String name, List<String> locations) {
        Label paths = lbl(String.join(", ", locations), "muted");
        paths.setTooltip(new Tooltip(String.join("\n", locations)));
        return new VBox(2, lbl(name, "bold"), paths);
    }

    private HBox buildMetaRowLayout(Node c1, Node c2, Node c3, Node c4, Node c5, Node c6) {
        StackPane p1 = new StackPane(c1); p1.setPrefWidth(42); p1.setMinWidth(42); p1.setAlignment(Pos.CENTER_LEFT);
        StackPane p2 = new StackPane(c2); p2.setPrefWidth(175); p2.setMinWidth(150); p2.setAlignment(Pos.CENTER_LEFT);
        StackPane p3 = new StackPane(c3); p3.setPrefWidth(76); p3.setMinWidth(74); p3.setAlignment(Pos.CENTER_LEFT);
        StackPane p4 = new StackPane(c4); p4.setPrefWidth(150); HBox.setHgrow(p4, Priority.ALWAYS); p4.setAlignment(Pos.CENTER_LEFT);
        StackPane p5 = new StackPane(c5); p5.setPrefWidth(120); HBox.setHgrow(p5, Priority.SOMETIMES); p5.setAlignment(Pos.CENTER_LEFT);
        StackPane p6 = new StackPane(c6); p6.setPrefWidth(78); p6.setMinWidth(76); p6.setAlignment(Pos.CENTER_RIGHT);

        HBox row = new HBox(10, p1, p2, p3, p4, p5, p6);
        row.setAlignment(Pos.CENTER_LEFT);
        return row;
    }

    private void refreshRightPane() {
        rightPane.getChildren().clear();

        Label heading = lbl(selected != null && selected.clean != null ? "复检结果" : "清理预览", "title");
        rightPane.getChildren().add(heading);

        // Risk stats for selected file (or entire queue)
        long highBefore = 0, medBefore = 0, lowBefore = 0;
        long highAfter = 0, medAfter = 0, lowAfter = 0;
        if (selected != null && selected.scan != null) {
            for (MetadataEntry e : selected.scan.entries()) {
                switch (e.riskLevel()) {
                    case "HIGH" -> highBefore++;
                    case "MEDIUM" -> medBefore++;
                    default -> lowBefore++;
                }
            }
            if (selected.clean != null) {
                for (MetadataEntry e : selected.clean.afterScan().entries()) {
                    switch (e.riskLevel()) {
                        case "HIGH" -> highAfter++;
                        case "MEDIUM" -> medAfter++;
                        default -> lowAfter++;
                    }
                }
            } else {
                for (MetadataEntry e : selected.scan.entries()) {
                    if (!selected.selectedKeys.contains(e.fieldKey())) {
                        switch (e.riskLevel()) {
                            case "HIGH" -> highAfter++;
                            case "MEDIUM" -> medAfter++;
                            default -> lowAfter++;
                        }
                    }
                }
            }
        }

        HBox riskCards = new HBox(8,
            riskStatCard("高风险", highBefore, highAfter, "risk-num-high", "risk-high"),
            riskStatCard("中风险", medBefore, medAfter, "risk-num-med", "risk-med"),
            riskStatCard("低风险", lowBefore, lowAfter, "risk-num-low", "risk-low")
        );
        rightPane.getChildren().add(riskCards);

        // Output directory card
        Label outTitle = lbl("副本输出目录", "section-title");
        Label outVal = lbl(customOutputDir == null ? "与原文件同目录（_clean 副本）" : customOutputDir.toString(), "muted");
        outVal.setWrapText(true);
        Button pickDir = btn("更改目录", "button", this::chooseOutputDir);
        pickDir.getStyleClass().add("btn-sm");
        Button resetDir = btn("恢复默认", "ghost", () -> {
            customOutputDir = null;
            refreshRightPane();
        });
        resetDir.getStyleClass().add("btn-sm");
        pickDir.setDisable(busy);
        resetDir.setDisable(busy || customOutputDir == null);

        VBox outCard = new VBox(8, outTitle, outVal, hbox(8, pickDir, resetDir));
        outCard.getStyleClass().add("subcard");
        rightPane.getChildren().add(outCard);

        // Sync info card
        long pendingCount = syncQueue.stream().filter(i -> !"SYNCED".equals(i.status())).count();
        Label syncBadge = !api.isLoggedIn()
            ? pill("离线模式", "pill-muted")
            : pendingCount > 0 ? pill("待补传 " + pendingCount, "pill-amber")
            : pill("已联机", "pill-green");
        HBox syncHead = hbox(8, lbl("平台同步状态", "section-title"), spacer(), syncBadge);
        Label syncDetail = lbl(lastSyncNotice, "muted");
        syncDetail.setWrapText(true);
        Label ruleDetail = lbl("当前策略：规则 v" + activeRules.versionNumber() + "（" + activeRules.items().stream().filter(RuleField::enabled).count() + " 项启用）", "muted");
        VBox syncCard = new VBox(6, syncHead, ruleDetail, syncDetail);
        syncCard.getStyleClass().add("subcard");
        rightPane.getChildren().add(syncCard);

        // Progress widgets
        if (busy) {
            rightPane.getChildren().addAll(progressLabel, progressBar, hbox(8, pauseJobBtn, cancelJobBtn));
            return;
        } else {
            List<QueueItem> failed = queue.stream().filter(i -> i.source != null && i.errorMessage != null && !i.skipped).toList();
            if (!failed.isEmpty()) {
                List<QueueItem> scans = failed.stream().filter(i -> i.scan == null).toList();
                List<QueueItem> cleans = failed.stream().filter(i -> i.scan != null && !i.selectedKeys.isEmpty()).toList();
                HBox retry = hbox(6);
                if (!scans.isEmpty()) retry.getChildren().add(btn("重试检测 (" + scans.size() + ")", "button", () -> scanItems(scans)));
                if (!cleans.isEmpty()) retry.getChildren().add(btn("重试清理 (" + cleans.size() + ")", "button", () -> cleanItems(cleans)));
                rightPane.getChildren().add(retry);
            }
        }

        Region grow = new Region();
        VBox.setVgrow(grow, Priority.ALWAYS);
        rightPane.getChildren().add(grow);

        // Clean buttons
        boolean canCleanSelected = selected != null && selected.scan != null && !selected.selectedKeys.isEmpty() && !busy;
        String cleanLabel = selected != null && selected.source == null
            ? "模拟清理当前项 (" + selected.selectedKeys.size() + " 项)"
            : "清理当前文件 (" + (selected == null ? 0 : selected.selectedKeys.size()) + " 项)";
        Button cleanOneBtn = btn(cleanLabel, "primary", () -> {
            if (selected != null) cleanItems(List.of(selected));
        });
        cleanOneBtn.setMaxWidth(Double.MAX_VALUE);
        cleanOneBtn.setDisable(!canCleanSelected);

        long readyBatch = queue.stream().filter(i -> i.scan != null && !i.selectedKeys.isEmpty() && i.clean == null).count();
        Button cleanBatchBtn = btn("批量清理队列 (" + readyBatch + " 个待处理)", "button", () -> {
            List<QueueItem> targets = queue.stream().filter(i -> i.scan != null && !i.selectedKeys.isEmpty() && i.clean == null).toList();
            if (!targets.isEmpty()) cleanItems(targets);
        });
        cleanBatchBtn.setMaxWidth(Double.MAX_VALUE);
        cleanBatchBtn.setDisable(readyBatch == 0 || busy);

        Label safetyNote = lbl("复检通过后另存副本，保留原件。", "muted");
        safetyNote.setWrapText(true);

        rightPane.getChildren().addAll(safetyNote, cleanOneBtn, cleanBatchBtn);
    }

    private VBox riskStatCard(String name, long before, long after, String numToneClass, String toneClass) {
        Label n = lbl(name, "muted");
        Label num = new Label(before + " → " + after);
        num.getStyleClass().addAll("risk-num", numToneClass);
        VBox card = new VBox(4, n, num);
        card.getStyleClass().addAll("risk-box", toneClass);
        card.setAlignment(Pos.CENTER_LEFT);
        HBox.setHgrow(card, Priority.ALWAYS);
        return card;
    }

    // ==================== File Import & Demo ====================

    private void setupDragAndDrop(BorderPane root) {
        root.setOnDragOver(e -> {
            if (!busy && e.getDragboard().hasFiles()) {
                e.acceptTransferModes(TransferMode.COPY);
                root.pseudoClassStateChanged(DROP_TARGET, true);
            }
            e.consume();
        });
        root.setOnDragExited(e -> root.pseudoClassStateChanged(DROP_TARGET, false));
        root.setOnDragDropped(e -> {
            root.pseudoClassStateChanged(DROP_TARGET, false);
            addPaths(e.getDragboard().getFiles().stream().map(File::toPath).toList());
            e.setDropCompleted(true);
            e.consume();
        });
    }

    private void chooseFiles() {
        FileChooser fc = new FileChooser();
        fc.setTitle("选择要检测的文件");
        fc.getExtensionFilters().add(new FileChooser.ExtensionFilter(
            "支持的文档与图片 (DOCX, XLSX, PPTX, PDF, JPG, PNG)",
            "*.docx", "*.xlsx", "*.pptx", "*.pdf", "*.jpg", "*.jpeg", "*.png",
            "*.DOCX", "*.XLSX", "*.PPTX", "*.PDF", "*.JPG", "*.JPEG", "*.PNG"
        ));
        List<File> files = fc.showOpenMultipleDialog(stage);
        if (files != null && !files.isEmpty()) {
            addPaths(files.stream().map(File::toPath).toList());
        }
    }

    private void chooseFolder() {
        DirectoryChooser dc = new DirectoryChooser();
        dc.setTitle("选择文件夹（自动递归扫描支持的文档与图片）");
        File dir = dc.showDialog(stage);
        if (dir == null) return;
        List<Path> found = new ArrayList<>();
        try {
            Files.walkFileTree(dir.toPath(), EnumSet.noneOf(FileVisitOption.class), 12, new SimpleFileVisitor<>() {
                @Override
                public FileVisitResult visitFile(Path file, java.nio.file.attribute.BasicFileAttributes attrs) {
                    if (!attrs.isSymbolicLink() && attrs.isRegularFile() && !MetadataEngine.detectFormat(file).isEmpty()) {
                        found.add(file);
                    }
                    return FileVisitResult.CONTINUE;
                }
            });
        } catch (IOException ex) {
            dialog("读取目录失败", ex.getMessage(), false);
        }
        if (found.isEmpty()) {
            dialog("未找到支持的文件", "该目录下未发现 DOCX / XLSX / PPTX / PDF / JPEG 文件。", false);
        } else {
            addPaths(found);
        }
    }

    private void chooseOutputDir() {
        DirectoryChooser dc = new DirectoryChooser();
        dc.setTitle("选择清理副本的输出目录");
        File dir = dc.showDialog(stage);
        if (dir != null && dir.isDirectory()) {
            customOutputDir = dir.toPath();
            refreshRightPane();
        }
    }

    private void addPaths(List<Path> paths) {
        if (busy || paths == null || paths.isEmpty()) return;
        List<Path> flattened = new ArrayList<>();
        for (Path p : paths) {
            if (Files.isSymbolicLink(p)) continue;
            if (Files.isDirectory(p)) {
                try (var stream = Files.walk(p, 10)) {
                    stream.filter(f -> !Files.isSymbolicLink(f) && Files.isRegularFile(f))
                        .filter(f -> !MetadataEngine.detectFormat(f).isEmpty())
                        .forEach(flattened::add);
                } catch (IOException ignored) {
                }
            } else {
                flattened.add(p);
            }
        }

        int skipped = 0;
        List<QueueItem> added = new ArrayList<>();
        for (Path raw : flattened) {
            Path canonical;
            try {
                canonical = raw.toRealPath();
            } catch (IOException e) {
                skipped++;
                continue;
            }
            String fmt = MetadataEngine.detectFormat(canonical);
            if (fmt.isEmpty() || queue.stream().anyMatch(i -> canonical.equals(i.source))) {
                skipped++;
                continue;
            }
            // Clear demo samples once real files are imported
            queue.removeIf(i -> i.source == null);
            long sizeBytes = 0;
            try { sizeBytes = Files.size(canonical); } catch (IOException ignored) {}
            QueueItem qi = new QueueItem(canonical.getFileName().toString(), fmt, formatSize(sizeBytes), canonical);
            queue.addFirst(qi);
            added.add(qi);
        }

        if (!added.isEmpty()) {
            resetFilters();
            selected = added.getFirst();
            refreshAll();
            // Automatically scan newly added files so users see real metadata values right away!
            scanItems(added);
        } else if (skipped > 0) {
            dialog("已跳过 " + skipped + " 项", "存在重复文件、符号链接或不支持的格式。", false);
        }
    }

    private void loadDemoSamples() {
        queue.clear();
        resetFilters();
        QueueItem q1 = new QueueItem("毕业论文_终稿.docx", "DOCX", "248 KB", null);
        q1.scan = new ScanResult(Path.of("毕业论文_终稿.docx"), "DOCX", "demo-1", activeRules.versionNumber(), List.of(
            new MetadataEntry("machine_name", "计算机名", "DESKTOP-A83K90", maskValue("machine_name", "DESKTOP-A83K90"), List.of("docProps/custom.xml:ComputerName"), "HIGH"),
            new MetadataEntry("author", "作者", "张三", maskValue("author", "张三"), List.of("docProps/core.xml:creator"), "MEDIUM"),
            new MetadataEntry("last_modified_by", "最后修改者", "Administrator", maskValue("last_modified_by", "Administrator"), List.of("docProps/core.xml:lastModifiedBy"), "MEDIUM"),
            new MetadataEntry("company", "所属公司", "星辰科技有限公司", maskValue("company", "星辰科技有限公司"), List.of("docProps/app.xml:Company"), "MEDIUM"),
            new MetadataEntry("created_time", "创建时间", "2026-03-15T10:30:00Z", maskValue("created_time", "2026-03-15T10:30:00Z"), List.of("docProps/core.xml:created"), "LOW"),
            new MetadataEntry("software", "生成软件", "Microsoft Word 16.0", maskValue("software", "Microsoft Word 16.0"), List.of("docProps/app.xml:Application"), "LOW")
        ), List.of());
        applyDefaultSelections(q1);

        QueueItem q2 = new QueueItem("现场勘察_01.jpg", "JPEG", "3.8 MB", null);
        q2.scan = new ScanResult(Path.of("现场勘察_01.jpg"), "JPEG", "demo-2", activeRules.versionNumber(), List.of(
            new MetadataEntry("gps", "GPS 坐标", "31.2304° N, 121.4737° E", maskValue("gps", "31.2304° N, 121.4737° E"), List.of("EXIF:GPSPosition"), "HIGH"),
            new MetadataEntry("device_model", "设备型号", "iPhone 16 Pro", maskValue("device_model", "iPhone 16 Pro"), List.of("EXIF:Model"), "MEDIUM"),
            new MetadataEntry("camera_make", "相机厂商", "Apple", maskValue("camera_make", "Apple"), List.of("EXIF:Make"), "LOW"),
            new MetadataEntry("capture_time", "拍摄时间", "2026:12:12 14:22:08", maskValue("capture_time", "2026:12:12 14:22:08"), List.of("EXIF:DateTimeOriginal"), "LOW")
        ), List.of());
        applyDefaultSelections(q2);

        QueueItem q3 = new QueueItem("对外合作方案.pdf", "PDF", "1.6 MB", null);
        q3.scan = new ScanResult(Path.of("对外合作方案.pdf"), "PDF", "demo-3", activeRules.versionNumber(), List.of(
            new MetadataEntry("author", "作者", "林晓", maskValue("author", "林晓"), List.of("PDF Info:Author", "PDF XMP:creator"), "MEDIUM"),
            new MetadataEntry("software", "生成软件", "Adobe Acrobat Pro 24", maskValue("software", "Adobe Acrobat Pro 24"), List.of("PDF Info:Producer", "PDF XMP:CreatorTool"), "LOW")
        ), List.of());
        applyDefaultSelections(q3);

        queue.addAll(List.of(q1, q2, q3));
        selected = q1;
        refreshAll();
    }

    private void applyDefaultSelections(QueueItem item) {
        item.selectedKeys.clear();
        if (item.scan == null) return;
        for (MetadataEntry e : item.scan.entries()) {
            boolean def = activeRules.find(e.fieldKey()).map(RuleField::defaultClean).orElse(true);
            if (def) item.selectedKeys.add(e.fieldKey());
        }
    }

    private void resetFilters() {
        showPlaintext = false;
        searchField.clear();
        for (var field : List.of(riskFilter, formatFilter, statusFilter)) field.getSelectionModel().selectFirst();
    }

    private void clearAccountView() {
        queue.clear();
        selected = null;
        customOutputDir = null;
        syncQueue.clear();
        activeRules = RuleSet.builtInDefault();
        localOnlyMode = true;
        resetFilters();
        refreshAll();
    }

    private void clearQueue() {
        if (queue.stream().anyMatch(i -> i.source != null)
            && !dialog("清空文件队列？", "仅清空列表，磁盘原件与已生成的清理副本保持不变。", true)) {
            return;
        }
        queue.clear();
        selected = null;
        refreshAll();
    }

    // ==================== Async Scan & Clean Jobs ====================

    private void scanAllPending() {
        List<QueueItem> pending = queue.stream().filter(i -> i.source != null && i.scan == null).toList();
        if (pending.isEmpty()) {
            dialog("提示", "队列中没有待检测的本机文件。", false);
            return;
        }
        scanItems(pending);
    }

    private boolean isLarge(QueueItem item) {
        if (item.source == null) return false;
        try {
            return Files.size(item.source) >= (20L << 20);
        } catch (IOException e) {
            return true; // Let the engine report missing/inaccessible files normally.
        }
    }

    private void scanItems(List<QueueItem> targets) {
        if (busy || targets.isEmpty()) return;
        showPlaintext = false;
        refreshCenterPane();
        RuleSet snapshotRules = activeRules; // Fixed rule version for the whole task (spec 3.2)
        record ScanOutcome(QueueItem item, ScanResult res, String error, boolean skipped) {}
        Map<QueueItem, ScanOutcome> outcomes = java.util.Collections.synchronizedMap(new LinkedHashMap<>());
        runAsync("正在检测元数据 (规则 v" + snapshotRules.versionNumber() + ")", targets.size(), (progressCb) -> {
            return batch.run(targets, BatchRunner.defaultLimit(), this::isLarge, item -> {
                if (item.source == null) return;
                try {
                    ScanResult res = MetadataEngine.scan(item.source, snapshotRules);
                    outcomes.put(item, new ScanOutcome(item, res, null, false));
                } catch (Exception ex) {
                    String msg = Objects.toString(ex.getMessage(), "文件解析失败");
                    boolean skip = msg.contains("跳过") || msg.contains("100 MB") || msg.contains("加密") || msg.contains("签名");
                    outcomes.put(item, new ScanOutcome(item, null, msg, skip));
                }
            }, progressCb::accept);
        }, completed -> {
            if (completed != null) {
                for (QueueItem item : completed) {
                    ScanOutcome o = outcomes.get(item);
                    if (o == null) continue;
                    if (o.res() != null) {
                        item.scan = o.res();
                        item.clean = null;
                        item.errorMessage = null;
                        item.skipped = false;
                        applyDefaultSelections(item);
                    } else {
                        item.scan = null;
                        item.clean = null;
                        item.selectedKeys.clear();
                        item.errorMessage = o.error();
                        item.skipped = o.skipped();
                    }
                }
            }
            refreshAll();
        });
    }

    private void cleanItems(List<QueueItem> targets) {
        if (busy || targets.isEmpty()) return;

        boolean hasDemo = targets.stream().allMatch(i -> i.source == null);
        if (hasDemo) {
            for (QueueItem demo : targets) {
                Set<String> remove = Set.copyOf(demo.selectedKeys);
                List<MetadataEntry> afterEntries = demo.scan.entries().stream().filter(e -> !remove.contains(e.fieldKey())).toList();
                ScanResult afterScan = new ScanResult(demo.scan.path(), demo.scan.fileFormat(), demo.scan.sha256(), demo.scan.ruleVersionNumber(), afterEntries, List.of());
                List<DiffEntry> diffs = new ArrayList<>();
                for (MetadataEntry b : demo.scan.entries()) {
                    boolean removed = remove.contains(b.fieldKey());
                    diffs.add(new DiffEntry(b.fieldKey(), b.fieldLabel(), b.riskLevel(), b.locations(),
                        b.rawValue(), b.maskedValue(), removed ? "—" : b.rawValue(), removed ? "—" : b.maskedValue(),
                        removed ? "CLEANED" : "KEPT"));
                }
                demo.clean = new CleanResult(demo.scan.path(), null, demo.scan, afterScan, remove, diffs, afterEntries.isEmpty() ? "CLEANED" : "PARTIAL");
            }
            refreshAll();
            return;
        }

        String outDesc = customOutputDir == null ? "各原文件所在目录" : customOutputDir.toString();
        if (targets.stream().anyMatch(i -> i.scan.ruleVersionNumber() != activeRules.versionNumber())) {
            dialog("规则已更新", "请先按当前规则重新检测待处理文件，再确认清理项。", false);
            return;
        }
        long retained = targets.stream().flatMap(i -> i.scan.entries().stream()
            .filter(e -> !i.selectedKeys.contains(e.fieldKey()))).count();
        long high = targets.stream().filter(i -> i.scan.entries().stream()
            .anyMatch(e -> "HIGH".equals(e.riskLevel()) && !i.selectedKeys.contains(e.fieldKey()))).count();
        if (!dialog("确认执行清理与复检",
            "即将处理 " + targets.size() + " 个文件，预计生成 " + targets.size() + " 份 _clean 副本。\n预计保留 " + retained + " 项元数据，其中 " + high + " 个文件仍含高风险项。\n输出位置：" + outDesc + "\n原文件保持只读不变。", true)) {
            return;
        }

        Instant startedAt = Instant.now();
        RuleSet snapshotRules = activeRules;
        Path outDirSnapshot = customOutputDir;

        record Request(QueueItem item, ScanResult scan, Set<String> keys) {}
        record CleanOutcome(CleanResult clean, String error) {}
        List<Request> jobs = targets.stream()
            .filter(i -> i.source != null && i.scan != null && !i.selectedKeys.isEmpty())
            .map(i -> new Request(i, i.scan, Set.copyOf(i.selectedKeys))).toList();
        Map<QueueItem, CleanOutcome> outcomes = java.util.Collections.synchronizedMap(new LinkedHashMap<>());
        runAsync("正在清理并复检副本", jobs.size(), (progressCb) -> {
            return batch.run(jobs, BatchRunner.defaultLimit(), request -> isLarge(request.item()), request -> {
                QueueItem item = request.item();
                try {
                    CleanResult cr = MetadataEngine.clean(request.scan(), request.keys(), outDirSnapshot, snapshotRules);
                    outcomes.put(item, new CleanOutcome(cr, null));
                } catch (Exception ex) {
                    String msg = Objects.toString(ex.getMessage(), "清理失败");
                    outcomes.put(item, new CleanOutcome(null, msg));
                }
            }, progressCb::accept).stream().map(Request::item).toList();
        }, processedList -> {
            if (processedList != null) {
                for (QueueItem item : processedList) {
                    CleanOutcome o = outcomes.get(item);
                    if (o == null) continue;
                    if (o.clean() != null) {
                        item.clean = o.clean();
                        item.errorMessage = null;
                    } else {
                        item.errorMessage = o.error();
                        item.skipped = false;
                    }
                }
            }
            refreshAll();
            if (processedList != null && !processedList.isEmpty()) {
                reportDesensitizedSummaryIfLoggedIn(processedList, snapshotRules.versionNumber(), startedAt, Instant.now());
            }
        });
    }

    /**
     * Builds a strictly whitelisted desensitized task summary and uploads it to Spring Boot (or queues offline per account).
     * Local-only mode NEVER queues or uploads anything (spec 3.3).
     */
    private void reportDesensitizedSummaryIfLoggedIn(List<QueueItem> processed, int ruleVersion, Instant startedAt, Instant completedAt) {
        if (localOnlyMode || !api.isLoggedIn()) {
            lastSyncNotice = "仅本机离线模式：本次处理未向平台上传任何记录";
            refreshRightPane();
            return;
        }

        // Aggregate strictly by (format, detectStatus, cleanOutcome, riskBefore, riskAfter, errorCode) — ZERO filenames/paths/values!
        Map<String, Integer> groupCounts = new LinkedHashMap<>();
        Map<String, SummaryGroup> groupMeta = new LinkedHashMap<>();
        Map<String, int[]> fieldCounts = new LinkedHashMap<>(); // hit, cleaned, residual
        Map<String, String> fieldLabels = new HashMap<>();

        for (QueueItem item : processed) {
            String fmt = item.format;
            String detectStatus = item.scan != null ? "SCANNED" : (item.skipped ? "SKIPPED" : "FAILED");
            String cleanOutcome;
            String riskBefore = item.scan != null ? item.scan.highestRisk() : "NONE";
            String riskAfter;
            String errCode = null;

            if (item.errorMessage != null) {
                cleanOutcome = item.skipped ? "SKIPPED" : "FAILED";
                riskAfter = riskBefore; // Conservative per spec 4.2
                errCode = item.skipped ? "SKIPPED_UNSUPPORTED" : "CLEAN_FAILED";
            } else if (item.clean != null) {
                cleanOutcome = item.clean.cleanOutcome();
                riskAfter = item.clean.afterScan().highestRisk();
                for (DiffEntry d : item.clean.diffs()) {
                    int[] arr = fieldCounts.computeIfAbsent(d.fieldKey(), k -> new int[3]);
                    arr[0]++;
                    if ("CLEANED".equals(d.state())) arr[1]++;
                    else arr[2]++;
                    fieldLabels.put(d.fieldKey(), d.fieldLabel());
                }
            } else {
                cleanOutcome = "NONE".equals(riskBefore) ? "NO_HIT" : "UNTOUCHED";
                riskAfter = riskBefore;
            }

            String key = fmt + "|" + detectStatus + "|" + cleanOutcome + "|" + riskBefore + "|" + riskAfter + "|" + Objects.toString(errCode, "");
            groupCounts.merge(key, 1, Integer::sum);
            groupMeta.putIfAbsent(key, new SummaryGroup(fmt, detectStatus, cleanOutcome, riskBefore, riskAfter, errCode, 0));
        }

        List<SummaryGroup> groups = new ArrayList<>();
        for (var e : groupCounts.entrySet()) {
            SummaryGroup m = groupMeta.get(e.getKey());
            groups.add(new SummaryGroup(m.fileFormat(), m.detectStatus(), m.cleanOutcome(), m.riskBefore(), m.riskAfter(), m.errorCode(), e.getValue()));
        }

        List<FieldStat> fields = new ArrayList<>();
        for (var e : fieldCounts.entrySet()) {
            int[] arr = e.getValue();
            fields.add(new FieldStat(e.getKey(), fieldLabels.getOrDefault(e.getKey(), e.getKey()), arr[0], arr[1], arr[2]));
        }

        String taskUuid = UUID.randomUUID().toString();
        TaskReportPayload payload = new TaskReportPayload(taskUuid, ruleVersion, startedAt, completedAt, groups, fields);
        UserInfo u = api.getCurrentUser();
        QueuedSyncItem syncItem = new QueuedSyncItem(taskUuid, u.id(), u.username(), "SYNCING", null, Instant.now(), payload);
        syncQueue.addFirst(syncItem);
        store.saveQueue(u.id(), syncQueue);
        lastSyncNotice = "正在同步脱敏摘要至平台...";
        updateHeaderStatus();
        refreshRightPane();

        Thread.startVirtualThread(() -> uploadOneSyncItem(syncItem));
    }

    private void uploadOneSyncItem(QueuedSyncItem item) {
        try {
            String displayId = api.submitTaskSummary(item.payload());
            Platform.runLater(() -> {
                replaceSyncItem(item.taskUuid(), new QueuedSyncItem(
                    item.taskUuid(), item.accountId(), item.username(), "SYNCED", "任务号 " + displayId, item.createdAt(), item.payload()
                ));
                lastSyncNotice = "✓ 已同步至平台：" + displayId + "（Web 端可实时查看）";
                updateHeaderStatus();
                refreshRightPane();
            });
        } catch (ApiClient.ApiClientException ex) {
            Platform.runLater(() -> {
                if (ex.status() == 401 || ex.status() == 403) {
                    // Explicit server rejection / account disabled: terminate online sync cleanly (spec 3.3)
                    replaceSyncItem(item.taskUuid(), new QueuedSyncItem(
                        item.taskUuid(), item.accountId(), item.username(), "FAILED", ex.getMessage(), item.createdAt(), item.payload()
                    ));
                    api.clearSession();
                    clearAccountView();
                    lastSyncNotice = "服务端拒绝同步：" + ex.getMessage() + "，请重新登录";
                    updateHeaderStatus();
                    refreshRightPane();
                    dialog("会话已终止", ex.getMessage(), false);
                } else if (ex.status() == 400 || ex.status() == 409) {
                    replaceSyncItem(item.taskUuid(), new QueuedSyncItem(
                        item.taskUuid(), item.accountId(), item.username(), "FAILED", ex.getMessage(), item.createdAt(), item.payload()
                    ));
                    lastSyncNotice = "同步失败：" + ex.getMessage();
                    updateHeaderStatus();
                    refreshRightPane();
                } else {
                    replaceSyncItem(item.taskUuid(), new QueuedSyncItem(
                        item.taskUuid(), item.accountId(), item.username(), "PENDING", ex.getMessage(), item.createdAt(), item.payload()
                    ));
                    lastSyncNotice = "网络异常，摘要已按账号隔离排队（待同步）";
                    updateHeaderStatus();
                    refreshRightPane();
                }
            });
        } catch (Exception ex) {
            Platform.runLater(() -> {
                replaceSyncItem(item.taskUuid(), new QueuedSyncItem(
                    item.taskUuid(), item.accountId(), item.username(), "FAILED", ex.getMessage(), item.createdAt(), item.payload()
                ));
                lastSyncNotice = "同步失败：" + ex.getMessage();
                updateHeaderStatus();
                refreshRightPane();
            });
        }
    }

    private void replaceSyncItem(String uuid, QueuedSyncItem updated) {
        for (int i = 0; i < syncQueue.size(); i++) {
            if (syncQueue.get(i).taskUuid().equals(uuid)) {
                syncQueue.set(i, updated);
                break;
            }
        }
        if (api.isLoggedIn()) {
            store.saveQueue(api.getCurrentUser().id(), syncQueue);
        }
    }

    // ==================== Auth & Rule Sync Dialogs ====================

    private void handleAuthButton() {
        if (busy || syncQueue.stream().anyMatch(i -> "SYNCING".equals(i.status()))) {
            dialog("仍有任务正在处理", "请等待同步结束，或先取消当前文件任务，再切换账号。", false);
            return;
        }
        if (api.isLoggedIn()) {
            Alert confirm = new Alert(Alert.AlertType.CONFIRMATION);
            confirm.initOwner(stage);
            confirm.getDialogPane().getStylesheets().addAll(stage.getScene().getStylesheets());
            confirm.setTitle("账号与会话");
            confirm.setHeaderText("当前登录：" + api.getCurrentUser().displayName() + " (" + api.getCurrentUser().roleName() + ")");
            confirm.setContentText("选择「确定」退出当前账号并返回登录窗口（退出后将清空当前账号队列与缓存视图）。");
            if (confirm.showAndWait().orElse(ButtonType.CANCEL) == ButtonType.OK) {
                stage.getScene().getRoot().setDisable(true);
                lastSyncNotice = "正在退出登录…";
                clearAccountView();
                Thread.startVirtualThread(() -> {
                    boolean confirmed = api.logout();
                    Platform.runLater(() -> {
                        lastSyncNotice = confirmed ? "已退出登录，当前仅在本机使用" : "已清除本地会话，未确认服务端注销";
                        stage.getScene().getRoot().setDisable(false);
                        refreshAll();
                        if (!confirmed) dialog("未能确认服务端注销", lastSyncNotice, false);
                        showLoginDialog();
                    });
                });
            }
        } else {
            showLoginDialog();
        }
    }

    private void showLoginDialog() {
        Stage dlg = new Stage();
        dlg.initOwner(stage);
        dlg.initModality(Modality.WINDOW_MODAL);
        dlg.setTitle("登录 MetaTrace 平台");

        TextField serverInput = new TextField(api.getServerUrl());
        serverInput.setPromptText("http://127.0.0.1:8080");

        TextField userInput = new TextField();
        userInput.setPromptText("用户名");

        PasswordField pwdInput = new PasswordField();
        pwdInput.setPromptText("密码");

        Label statusLbl = lbl("登录后同步规则和任务摘要，原文件留在本机。", "muted");
        statusLbl.setWrapText(true);

        Button loginBtn = btn("登录", "primary", () -> {});
        loginBtn.setMaxWidth(Double.MAX_VALUE);

        Button offlineBtn = btn("仅在本机使用（离线）", "button", () -> {
            localOnlyMode = true;
            api.clearSession();
            syncQueue.clear();
            showPlaintext = false;
            activeRules = RuleSet.builtInDefault();
            lastSyncNotice = "仅本机离线模式（使用内置规则，不上报平台）";
            refreshAll();
            dlg.close();
        });
        offlineBtn.setMaxWidth(Double.MAX_VALUE);

        // Quick fill pills for acceptance demo
        Button qAlice = btn("alice (用户甲)", "ghost", () -> { userInput.setText("alice"); pwdInput.setText("Meta@123456"); });
        Button qBob = btn("bob (用户乙)", "ghost", () -> { userInput.setText("bob"); pwdInput.setText("Meta@123456"); });
        Button qAdmin = btn("admin (管理员)", "ghost", () -> { userInput.setText("admin"); pwdInput.setText("Admin@123456"); });
        qAlice.getStyleClass().add("btn-sm"); qBob.getStyleClass().add("btn-sm"); qAdmin.getStyleClass().add("btn-sm");

        Runnable doLogin = () -> {
            if (loginBtn.isDisabled()) return;
            String srv = serverInput.getText().trim();
            String u = userInput.getText().trim();
            String p = pwdInput.getText();
            if (u.isEmpty() || p.isEmpty()) {
                statusLbl.setText("请输入用户名和密码");
                statusLbl.setStyle("-fx-text-fill: #ba3658;");
                return;
            }
            api.setServerUrl(srv);
            store.saveServerUrl(srv);
            loginBtn.setDisable(true);
            offlineBtn.setDisable(true);
            statusLbl.setText("正在验证身份...");
            statusLbl.setStyle("-fx-text-fill: #3858ce;");

            Thread.startVirtualThread(() -> {
                try {
                    UserInfo info = api.login(u, p);
                    if (info.mustChangePassword()) {
                        Platform.runLater(() -> {
                            dlg.close();
                            showForceChangePasswordDialog(p);
                        });
                        return;
                    }
                    RuleSet rules = api.fetchActiveRules();
                    store.saveCachedRules(info.id(), rules);
                    List<QueuedSyncItem> savedQueue = store.loadQueue(info.id());
                    Platform.runLater(() -> {
                        clearAccountView();
                        localOnlyMode = false;
                        activeRules = rules;
                        syncQueue.clear();
                        syncQueue.addAll(savedQueue);
                        List<QueuedSyncItem> pendingRetries = savedQueue.stream()
                            .filter(i -> "PENDING".equals(i.status()))
                            .toList();
                        lastSyncNotice = pendingRetries.isEmpty()
                            ? "已在线登录 (" + info.displayName() + ") · 规则 v" + rules.versionNumber() + " 已同步"
                            : "已在线登录 (" + info.displayName() + ") · 正在补传 " + pendingRetries.size() + " 条待同步摘要...";
                        refreshAll();
                        dlg.close();
                        for (QueuedSyncItem pItem : pendingRetries) {
                            replaceSyncItem(pItem.taskUuid(), new QueuedSyncItem(
                                pItem.taskUuid(), pItem.accountId(), pItem.username(), "SYNCING", null, pItem.createdAt(), pItem.payload()
                            ));
                            Thread.startVirtualThread(() -> uploadOneSyncItem(pItem));
                        }
                    });
                } catch (Exception ex) {
                    Platform.runLater(() -> {
                        api.clearSession();
                        loginBtn.setDisable(false);
                        offlineBtn.setDisable(false);
                        statusLbl.setText(Objects.toString(ex.getMessage(), "登录失败"));
                        statusLbl.setStyle("-fx-text-fill: #ba3658;");
                    });
                }
            });
        };

        dlg.setOnCloseRequest(e -> { if (loginBtn.isDisabled()) e.consume(); });
        loginBtn.setOnAction(e -> doLogin.run());
        pwdInput.setOnAction(e -> doLogin.run());

        HBox accounts = hbox(6, qAlice, qBob, qAdmin);
        accounts.setVisible(false);
        accounts.managedProperty().bind(accounts.visibleProperty());
        Button examples = btn("使用演示账号", "ghost", () -> {
            accounts.setVisible(!accounts.isVisible());
            dlg.sizeToScene();
        });
        Label title = lbl("MetaTrace", "heading");
        title.setAlignment(Pos.CENTER);
        title.setMaxWidth(Double.MAX_VALUE);
        statusLbl.setAlignment(Pos.CENTER);
        statusLbl.setMaxWidth(Double.MAX_VALUE);
        Label guide = lbl("请联系管理员创建账号并分配角色。首次登录时使用临时密码，并按提示设置新密码。", "account-guide");
        guide.setWrapText(true);
        guide.setMaxWidth(Double.MAX_VALUE);
        guide.setVisible(false);
        guide.managedProperty().bind(guide.visibleProperty());
        Button help = btn("如何获取账号？", "ghost", () -> {
            guide.setVisible(!guide.isVisible());
            dlg.sizeToScene();
            if (guide.isVisible()) reveal(guide);
        });
        help.setMaxWidth(Double.MAX_VALUE);
        guide.visibleProperty().addListener((o, old, shown) -> help.setText(shown ? "收起账号说明" : "如何获取账号？"));
        serverInput.setAccessibleText("服务地址");
        userInput.setAccessibleText("用户名");
        pwdInput.setAccessibleText("密码");
        userInput.setOnAction(e -> pwdInput.requestFocus());
        VBox box = new VBox(10, title, statusLbl,
            lbl("用户名", "field-label"), userInput,
            lbl("密码", "field-label"), pwdInput,
            lbl("服务地址", "field-label"), serverInput,
            loginBtn, offlineBtn, help, guide
        );
        VBox.setMargin(loginBtn, new Insets(10, 0, 0, 0));
        if (Boolean.getBoolean("metatrace.demo")) box.getChildren().addAll(new Separator(), examples, accounts);
        box.setPrefWidth(440);
        box.getStyleClass().add("login-panel");

        Scene s = new Scene(box);
        applyTheme(s);
        dlg.setScene(s);
        dlg.setResizable(false);
        dlg.setOnShown(e -> { userInput.requestFocus(); reveal(box); });
        dlg.showAndWait();
    }

    private void showForceChangePasswordDialog(String currentPwd) {
        Stage dlg = new Stage();
        dlg.initOwner(stage);
        dlg.initModality(Modality.WINDOW_MODAL);
        dlg.setTitle("首次登录强制修改密码");
        dlg.setOnCloseRequest(e -> api.clearSession());

        PasswordField newPwd = new PasswordField();
        newPwd.setPromptText("新密码（至少 8 位，需含字母和数字）");
        PasswordField confirmPwd = new PasswordField();
        confirmPwd.setPromptText("再次输入新密码");
        Label err = lbl("首次登录或重置密码后必须先修改密码，修改后请使用新密码重新登录。", "muted");
        err.setWrapText(true);

        Button submit = btn("确认修改密码", "primary", () -> {
            if (newPwd.getText().length() < 8 || !newPwd.getText().equals(confirmPwd.getText())) {
                err.setText("新密码需不少于 8 位且两次输入一致");
                err.setStyle("-fx-text-fill: #ba3658;");
                return;
            }
            String next = newPwd.getText();
            Thread.startVirtualThread(() -> {
                try {
                    api.changePassword(currentPwd, next);
                    Platform.runLater(() -> {
                        dlg.close();
                        dialog("密码修改成功", "请使用新密码重新登录。", false);
                        showLoginDialog();
                    });
                } catch (Exception ex) {
                    Platform.runLater(() -> {
                        err.setText(ex.getMessage());
                        err.setStyle("-fx-text-fill: #ba3658;");
                    });
                }
            });
        });
        submit.setMaxWidth(Double.MAX_VALUE);

        VBox box = new VBox(12, lbl("请设置新登录密码", "title"), err, newPwd, confirmPwd, submit);
        box.setPadding(new Insets(22));
        box.setPrefWidth(400);
        box.getStyleClass().add("panel");
        Scene s = new Scene(box);
        applyTheme(s);
        dlg.setScene(s);
        dlg.showAndWait();
    }

    private void syncRulesFromServer() {
        if (busy) {
            dialog("任务进行中", "请在本次检测或复检结束后再同步规则。", false);
            return;
        }
        if (!api.isLoggedIn()) {
            dialog("离线模式", "请先登录平台账号后再同步管理员发布的最新清理规则。", false);
            return;
        }
        Long accountId = api.getCurrentUser().id();
        Thread.startVirtualThread(() -> {
            try {
                RuleSet rules = api.fetchActiveRules();
                store.saveCachedRules(accountId, rules);
                Platform.runLater(() -> {
                    if (!api.isLoggedIn() || !Objects.equals(api.getCurrentUser().id(), accountId)) return;
                    if (busy) {
                        dialog("任务进行中", "当前任务仍使用原规则。请在任务结束后重新同步。", false);
                        return;
                    }
                    activeRules = rules;
                    lastSyncNotice = "已同步最新生效规则：v" + rules.versionNumber();
                    refreshAll();
                    dialog("规则同步成功", "已拉取最新生效规则版本 v" + rules.versionNumber() + "（后续新检测任务生效）。", false);
                });
            } catch (Exception ex) {
                Platform.runLater(() -> dialog("同步失败", Objects.toString(ex.getMessage(), "无法连接服务器"), false));
            }
        });
    }

    private void showSyncQueueDialog() {
        Stage dlg = new Stage();
        dlg.initOwner(stage);
        dlg.initModality(Modality.WINDOW_MODAL);
        dlg.setTitle("脱敏任务同步队列");

        VBox list = new VBox(8);
        Runnable render = () -> {
            list.getChildren().clear();
            if (syncQueue.isEmpty()) {
                list.getChildren().add(lbl("当前账号暂无同步记录。", "muted"));
                return;
            }
            for (QueuedSyncItem item : List.copyOf(syncQueue)) {
                Label st = switch (item.status()) {
                    case "SYNCED" -> pill("已同步", "pill-green");
                    case "SYNCING" -> pill("同步中", "pill-blue");
                    case "PENDING" -> pill("待同步", "pill-amber");
                    default -> pill("同步失败", "pill-red");
                };
                Label info = lbl("任务 " + item.taskUuid().substring(0, 8) + " · 规则 v" + item.payload().ruleVersionNumber()
                    + (item.lastError() != null ? " · " + item.lastError() : ""), "soft");
                info.setWrapText(true);
                HBox.setHgrow(info, Priority.ALWAYS);

                HBox row = hbox(10, st, info);
                if (!"SYNCED".equals(item.status()) && !"SYNCING".equals(item.status()) && api.isLoggedIn()) {
                    Button retry = btn("补传", "button", () -> {
                        replaceSyncItem(item.taskUuid(), new QueuedSyncItem(item.taskUuid(), item.accountId(),
                            item.username(), "SYNCING", null, item.createdAt(), item.payload()));
                        dlg.close();
                        Thread.startVirtualThread(() -> uploadOneSyncItem(item));
                    });
                    retry.getStyleClass().add("btn-sm");
                    row.getChildren().add(retry);
                }
                row.getStyleClass().add("subcard");
                list.getChildren().add(row);
            }
        };
        render.run();

        Button clearBtn = btn("清空本机队列", "danger", () -> {
            if (syncQueue.stream().anyMatch(i -> "SYNCING".equals(i.status()))) {
                dialog("正在同步", "请等本次同步完成后再清除队列。", false);
                return;
            }
            if (!dialog("清空当前账号的队列？", "尚未同步的摘要将无法补传，平台历史记录不受影响。", true)) return;
            syncQueue.clear();
            if (api.isLoggedIn()) store.saveQueue(api.getCurrentUser().id(), syncQueue);
            updateHeaderStatus();
            render.run();
        });
        clearBtn.getStyleClass().add("btn-sm");
        Button closeBtn = btn("关闭", "button", dlg::close);
        closeBtn.getStyleClass().add("btn-sm");

        ScrollPane sp = new ScrollPane(list);
        sp.setFitToWidth(true);
        sp.setPrefHeight(300);

        VBox root = new VBox(12,
            lbl("脱敏摘要上报队列（按当前登录账号隔离，不含原文件与元数据原值）", "section-title"),
            sp,
            hbox(10, clearBtn, spacer(), closeBtn)
        );
        root.setPadding(new Insets(18));
        root.setPrefWidth(540);
        root.getStyleClass().add("panel");
        Scene s = new Scene(root);
        applyTheme(s);
        dlg.setScene(s);
        dlg.showAndWait();
    }

    private void exportLocalCertificate(QueueItem item) {
        if (item == null || item.clean == null || item.clean.outputPath() == null) return;
        try {
            CleanResult cr = item.clean;
            Path outCopy = cr.outputPath();
            String copyName = outCopy.getFileName().toString();
            int dot = copyName.lastIndexOf('.');
            String certName = (dot > 0 ? copyName.substring(0, dot) : copyName) + "_合规凭证.html";
            Path certPath = outCopy.getParent().resolve(certName);

            String nowStr = java.time.ZonedDateTime.now(java.time.ZoneId.of("Asia/Shanghai"))
                .format(java.time.format.DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss"));
            StringBuilder rows = new StringBuilder();
            for (DiffEntry d : cr.diffs()) {
                String beforeTxt = showPlaintext ? d.beforeRaw() : d.beforeMasked();
                String afterTxt = "CLEANED".equals(d.state()) ? "—" : (showPlaintext ? d.afterRaw() : d.afterMasked());
                String stTxt = "CLEANED".equals(d.state()) ? "已清除" : "RESIDUAL".equals(d.state()) ? "残留" : "保留";
                String badgeCls = "CLEANED".equals(d.state()) ? "ok" : "RESIDUAL".equals(d.state()) ? "err" : "warn";
                rows.append("<tr><td><strong>").append(escHtml(d.fieldLabel())).append("</strong><div class='sub'>")
                    .append(escHtml(String.join(", ", d.locations()))).append("</div></td><td>")
                    .append(escHtml(riskZh(d.riskLevel()))).append("</td><td>")
                    .append(escHtml(beforeTxt)).append("</td><td>")
                    .append(escHtml(afterTxt)).append("</td><td><span class='badge ").append(badgeCls).append("'>")
                    .append(stTxt).append("</span></td></tr>");
            }
            String html = """
                <!doctype html><html lang="zh-CN"><head><meta charset="utf-8"><title>MetaTrace 元数据清理合规凭证</title>
                <style>body{font-family:-apple-system,BlinkMacSystemFont,"PingFang SC","Microsoft YaHei UI",sans-serif;background:#f4f6fa;color:#101114;margin:0;padding:28px}
                .sheet{max-width:860px;margin:0 auto;background:#fff;border:1px solid #dfe2ea;border-radius:14px;padding:30px 34px;box-shadow:0 8px 24px rgba(15,23,42,.06)}
                h1{margin:0;font-size:22px}.lead{color:#626675;font-size:13px;margin:6px 0 20px}.grid{display:grid;grid-template-columns:1fr 1fr;gap:12px;margin-bottom:20px}
                .kv{background:#f8f9fc;border:1px solid #dfe2ea;border-radius:10px;padding:11px 14px;font-size:12.5px}.kv span{display:block;color:#626675;margin-bottom:4px}
                .mono{font-family:ui-monospace,SFMono-Regular,Menlo,monospace;word-break:break-all;font-size:11.5px}
                table{width:100%;border-collapse:collapse;font-size:13px;margin-top:10px}th{background:#f4f6fa;color:#626675;text-align:left;padding:10px;border-bottom:1.5px solid #cdd3e0}
                td{padding:10px;border-bottom:1px solid #dfe2ea;vertical-align:top}.sub{font-size:11px;color:#626675;margin-top:2px}
                .badge{display:inline-block;padding:2px 9px;border-radius:99px;font-size:12px;font-weight:600}.ok{background:#e1f7f0;color:#087860}.warn{background:#fff2dc;color:#914e03}.err{background:#ffebef;color:#b02b4b}
                .foot{margin-top:20px;font-size:12px;color:#626675;border-top:1px solid #dfe2ea;padding-top:12px;display:flex;justify-content:space-between}
                @media print{body{background:#fff;padding:0}.sheet{border:0;box-shadow:none}}</style></head><body><div class="sheet">
                <h1>净迹 MetaTrace · 元数据清理合规凭证</h1>
                <p class="lead">本凭证完全在本机生成，未上传任何原文件、文件名或元数据原值（支持浏览器打印/另存为 PDF）。</p>
                <div class="grid">
                  <div class="kv"><span>原文件</span><strong>%s (%s)</strong></div>
                  <div class="kv"><span>清理副本</span><strong>%s</strong></div>
                  <div class="kv"><span>原件 SHA-256</span><strong class="mono">%s</strong></div>
                  <div class="kv"><span>副本 SHA-256</span><strong class="mono">%s</strong></div>
                  <div class="kv"><span>生效规则 / 生成时间</span><strong>规则 v%d · %s (北京时间)</strong></div>
                  <div class="kv"><span>复检结论</span><strong>%s（清除 %d 项，保留 %d 项，展示模式：%s）</strong></div>
                </div>
                <table><thead><tr><th>元数据字段 / 位置</th><th>风险等级</th><th>清除前</th><th>清除后</th><th>复检状态</th></tr></thead><tbody>%s</tbody></table>
                <div class="foot"><span>净迹 MetaTrace Desktop Client v1.0</span><span>原件保持只读未被修改</span></div></div></body></html>
                """.formatted(
                escHtml(item.name), escHtml(item.format), escHtml(copyName),
                escHtml(cr.beforeScan().sha256()), escHtml(cr.afterScan().sha256()),
                cr.beforeScan().ruleVersionNumber(), escHtml(nowStr),
                "CLEANED".equals(cr.cleanOutcome()) ? "彻底清理无残留" : "部分清理",
                cr.cleanedCount(), cr.keptCount(), showPlaintext ? "本机明文" : "脱敏遮罩",
                rows.toString()
            );
            Files.writeString(certPath, html, java.nio.charset.StandardCharsets.UTF_8);
            LocalStore.revealInFileManager(certPath);
            dialog("合规凭证已导出", "已在本机生成可打印合规凭证：\n" + certPath, false);
        } catch (Exception ex) {
            dialog("导出失败", Objects.toString(ex.getMessage(), "无法写入凭证文件"), false);
        }
    }

    private static String escHtml(String s) {
        if (s == null) return "";
        return s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;");
    }

    private void openWebPortal() {
        String url = api.getServerUrl();
        Thread.startVirtualThread(() -> {
            try {
                if (Desktop.isDesktopSupported() && Desktop.getDesktop().isSupported(Desktop.Action.BROWSE)) {
                    Desktop.getDesktop().browse(URI.create(url));
                } else if (LocalStore.isMac()) {
                    new ProcessBuilder("open", url).start();
                } else if (LocalStore.isWindows()) {
                    new ProcessBuilder("cmd", "/c", "start", url).start();
                }
            } catch (Exception ex) {
                Platform.runLater(() -> dialog("提示", "请在浏览器打开：" + url, false));
            }
        });
    }

    // ==================== Async Helper ====================

    @FunctionalInterface
    private interface ProgressCallback {
        void accept(int step, String msg);
    }

    @FunctionalInterface
    private interface JobBody<T> {
        T run(ProgressCallback cb) throws Exception;
    }

    private <T> void runAsync(String title, int totalSteps, JobBody<T> body, java.util.function.Consumer<T> onDone) {
        busy = true;
        leftCol.setDisable(true);
        centerPane.setDisable(true);
        batch = new BatchRunner();
        paused = false;
        pauseJobBtn.setText("暂停");
        pauseJobBtn.setDisable(false);
        cancelJobBtn.setDisable(false);
        progressBar.setProgress(0);
        progressBar.setVisible(true);
        progressBar.setManaged(true);
        progressLabel.setText(title + "...");
        progressLabel.setVisible(true);
        progressLabel.setManaged(true);
        cancelJobBtn.setVisible(true);
        cancelJobBtn.setManaged(true);
        refreshRightPane();

        Task<T> task = new Task<>() {
            @Override
            protected T call() throws Exception {
                return body.run((step, msg) -> {
                    updateProgress(step, Math.max(1, totalSteps));
                    updateMessage(msg);
                });
            }
        };
        progressBar.progressProperty().bind(task.progressProperty());
        progressLabel.textProperty().bind(task.messageProperty());

        task.setOnSucceeded(e -> {
            finishAsync();
            onDone.accept(task.getValue());
        });
        task.setOnFailed(e -> {
            finishAsync();
            dialog("任务异常", Objects.toString(task.getException().getMessage(), "执行失败"), false);
            refreshAll();
        });
        Thread.startVirtualThread(task);
    }

    private void finishAsync() {
        busy = false;
        leftCol.setDisable(false);
        centerPane.setDisable(false);
        progressBar.progressProperty().unbind();
        progressLabel.textProperty().unbind();
        progressBar.setVisible(false);
        progressBar.setManaged(false);
        progressLabel.setVisible(false);
        progressLabel.setManaged(false);
        cancelJobBtn.setVisible(false);
        cancelJobBtn.setManaged(false);
    }

    // ==================== UI Utilities ====================

    private Label lbl(String text, String cls) {
        Label l = new Label(text);
        if (cls != null && !cls.isEmpty()) l.getStyleClass().add(cls);
        return l;
    }

    private Label pill(String text, String colorCls) {
        Label l = new Label(text);
        l.getStyleClass().addAll("pill", colorCls);
        return l;
    }

    private Label riskPill(String risk) {
        String cls = switch (risk == null ? "" : risk.toUpperCase(Locale.ROOT)) {
            case "HIGH" -> "pill-red";
            case "MEDIUM" -> "pill-amber";
            case "LOW" -> "pill-blue";
            default -> "pill-green";
        };
        return pill(riskZh(risk), cls);
    }

    // Reuse one timeline per surface so rapid file selection cannot stack animations.
    private void reveal(Node surface) {
        if (REDUCE_MOTION) return;
        Timeline entrance = (Timeline) surface.getProperties().computeIfAbsent("metatrace.entrance", key ->
            new Timeline(
                new KeyFrame(Duration.ZERO,
                    new KeyValue(surface.opacityProperty(), .35),
                    new KeyValue(surface.translateYProperty(), 7)),
                new KeyFrame(Duration.millis(280),
                    new KeyValue(surface.opacityProperty(), 1, EASE),
                    new KeyValue(surface.translateYProperty(), 0, EASE))));
        entrance.playFromStart();
    }

    private Button btn(String text, String cls, Runnable action) {
        Button b = new Button(text);
        if (cls != null && !cls.isEmpty() && !"button".equals(cls)) b.getStyleClass().add(cls);
        b.setOnAction(e -> action.run());
        if (!REDUCE_MOTION) {
            ScaleTransition feedback = new ScaleTransition(Duration.millis(125), b);
            feedback.setInterpolator(EASE);
            b.armedProperty().addListener((o, previous, armed) -> {
                feedback.stop();
                double scale = armed ? .97 : 1;
                feedback.setToX(scale);
                feedback.setToY(scale);
                feedback.playFromStart();
            });
        }
        return b;
    }

    private HBox hbox(double gap, Node... nodes) {
        HBox h = new HBox(gap, nodes);
        h.setAlignment(Pos.CENTER_LEFT);
        return h;
    }

    private Region spacer() {
        Region r = new Region();
        HBox.setHgrow(r, Priority.ALWAYS);
        return r;
    }

    private SVGPath svg(String path, String fill) {
        SVGPath s = new SVGPath();
        s.setContent(path);
        s.setFill(Color.web(fill));
        return s;
    }

    private boolean dialog(String header, String content, boolean confirm) {
        Alert a = new Alert(confirm ? Alert.AlertType.CONFIRMATION : Alert.AlertType.INFORMATION);
        a.initOwner(stage);
        a.getDialogPane().getStylesheets().addAll(stage.getScene().getStylesheets());
        a.setTitle("MetaTrace");
        a.setHeaderText(header);
        a.setContentText(content);
        return a.showAndWait().orElse(ButtonType.CANCEL) == ButtonType.OK;
    }

    private String formatSize(long bytes) {
        if (bytes < 1024) return bytes + " B";
        if (bytes < 1024 * 1024) return String.format(Locale.ROOT, "%.1f KB", bytes / 1024.0);
        return String.format(Locale.ROOT, "%.2f MB", bytes / (1024.0 * 1024.0));
    }

    public static void main(String[] args) {
        launch(args);
    }
}
