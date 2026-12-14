import javafx.application.Application;
import javafx.geometry.*;
import javafx.scene.*;
import javafx.scene.control.*;
import javafx.scene.input.TransferMode;
import javafx.scene.layout.*;
import javafx.scene.shape.SVGPath;
import javafx.stage.*;
import java.io.File;
import java.util.*;

public class MetaTrace extends Application {
    record Item(String name, String size, File source, List<String> fields) {
        String risk() {
            if (fields == null) return "待检测";
            if (fields.contains("GPS 坐标") || fields.contains("计算机名")) return "高风险";
            if (fields.isEmpty()) return "未命中";
            return fields.stream().allMatch(f -> f.equals("拍摄时间") || f.equals("生成软件")) ? "低风险" : "中风险";
        }
    }
    final List<Item> items = new ArrayList<>();
    final VBox rows = new VBox(), details = new VBox(14);
    final Label count = label("", "muted");
    final TextField search = new TextField();
    final ComboBox<String> filter = new ComboBox<>();
    Item selected;
    Stage window;

    Label label(String text, String style) {
        Label l = new Label(text);
        l.getStyleClass().add(style);
        return l;
    }
    Region gap() {
        Region r = new Region();
        HBox.setHgrow(r, Priority.ALWAYS);
        return r;
    }
    HBox line(Node... nodes) {
        HBox h = new HBox(12, nodes);
        h.setAlignment(Pos.CENTER_LEFT);
        return h;
    }
    Button button(String text, String style, Runnable action) {
        Button b = new Button(text);
        b.getStyleClass().add(style);
        b.setOnAction(e -> action.run());
        return b;
    }
    void sample() {
        items.removeIf(i -> i.source == null);
        items.addAll(List.of(
            new Item("现场勘察_01.jpg","3.8 MB",null,List.of("GPS 坐标","设备型号","拍摄时间")),
            new Item("项目报价单.xlsx","286 KB",null,List.of("计算机名","公司")),
            new Item("设计方案.pdf","1.6 MB",null,List.of("作者","生成软件")),
            new Item("会议纪要.docx","94 KB",null,List.of("最后修改者")),
            new Item("发布说明.pptx","5.2 MB",null,List.of())));
        selected = items.stream().filter(i -> i.source == null).findFirst().orElseThrow();
        search.clear();
        filter.setValue("全部风险");
        refresh();
    }
    void add(List<File> files) {
        if (files == null) return;
        int skipped = 0;
        for (File f : files) {
            if (!f.isFile() || !f.getName().matches("(?i).+\\.(docx|xlsx|pptx|pdf|jpe?g)") ||
                items.stream().anyMatch(i -> f.equals(i.source))) { skipped++; continue; }
            selected = new Item(f.getName(), Math.max(1,f.length()/1024)+" KB",f,null);
            items.addFirst(selected);
        }
        search.clear();
        filter.setValue("全部风险");
        refresh();
        if (skipped > 0) dialog("已跳过 "+skipped+" 项","文件重复、格式不支持或不是普通文件。",false);
    }
    boolean dialog(String title,String message,boolean confirm) {
        Alert a = new Alert(confirm ? Alert.AlertType.CONFIRMATION : Alert.AlertType.INFORMATION);
        a.initOwner(window);
        a.setTitle("净迹");
        a.setHeaderText(title);
        a.setContentText(message);
        return a.showAndWait().orElse(ButtonType.CANCEL) == ButtonType.OK;
    }
    void refresh() {
        var visible = items.stream().filter(i -> i.name.toLowerCase(Locale.ROOT).contains(search.getText().strip().toLowerCase(Locale.ROOT)))
            .filter(i -> filter.getSelectionModel().getSelectedIndex() <= 0 || i.risk().equals(filter.getValue())).toList();
        if (!visible.contains(selected)) selected = visible.isEmpty() ? null : visible.getFirst();
        count.setText("显示 "+visible.size()+" / "+items.size()+" 个文件");
        rows.getChildren().clear();
        if (visible.isEmpty()) rows.getChildren().add(label("没有匹配的文件","empty"));
        for (Item i : visible) {
            String ext = i.name.substring(i.name.lastIndexOf('.')+1).toUpperCase(Locale.ROOT);
            Label icon = label(ext.substring(0,1),"file");
            icon.getStyleClass().add(ext);
            Label name = label(i.name,"bold");
            name.setMaxWidth(260);
            name.setTooltip(new Tooltip(i.name));
            var meta = new VBox(5,name,label(i.size+"   ·   "+(i.source==null?"演示样本":"本地文件"),"muted"));
            Label risk = label(i.risk(),switch(i.risk()) {
                case "高风险" -> "red"; case "中风险" -> "amber"; case "未命中" -> "green"; default -> "muted";
            });
            var row = line(icon,meta,gap(),risk);
            row.getStyleClass().add(i == selected ? "picked":"row");
            row.setOnMouseClicked(e -> { selected=i; refresh(); });
            rows.getChildren().add(row);
        }
        inspect();
    }
    void inspect() {
        details.getChildren().clear();
        Item i = selected;
        if (i == null) { details.getChildren().add(label("选择文件查看详情","muted")); return; }
        details.getChildren().addAll(line(label("风险详情","title"),gap(),button("移除","link",()->{items.remove(i);scans.remove(i);refresh();})),
            label(i.name,"bold"),new Separator());
        if (i.fields == null || i.fields.isEmpty()) {
            Label hint = label(i.fields == null ? "检测文件级元数据。结果仅保存在本机，不检查正文、批注或附件。":"未命中当前规则。请另行检查正文、批注和附件。","muted");
            hint.setWrapText(true);
            details.getChildren().add(hint);
            if(i.fields==null) details.getChildren().add(button("开始检测","primary",()->scan(i)));
            return;
        }
        details.getChildren().add(label("选择要清除的字段"+(i.source==null?"  ·  演示":""),"muted"));
        List<CheckBox> checks = new ArrayList<>();
        Button preview = button("预览清理方案","primary",()->{
            var fields = checks.stream().filter(CheckBox::isSelected).map(CheckBox::getText).toList();
            if (i.source!=null) {
                if(dialog("确认生成副本","将清除 "+String.join("、",fields)+"。复检通过后保存至原目录，保留原件。",true))
                    runJob("正在清理与复检",()->Metadata.clean(scans.get(i),Set.copyOf(fields)),
                        path->dialog("副本已通过字段复检",path.toString()+"\n保留风险项 "+(i.fields.size()-fields.size())+" 个。请打开副本核对内容。",false));
                return;
            }
            if (dialog("模拟清理 "+fields.size()+" 项","将移除 "+String.join("、",fields)+"。仅更新演示样本，不生成文件。",true)) {
                selected = new Item(i.name,i.size,null,i.fields.stream().filter(f->!fields.contains(f)).toList());
                items.set(items.indexOf(i),selected);
                refresh();
            }
        });
        for (String f : i.fields) {
            CheckBox c = new CheckBox(f);
            checks.add(c);
            c.setSelected(true);
            c.setOnAction(e -> preview.setDisable(checks.stream().noneMatch(CheckBox::isSelected)));
            String value = switch(f) {
                case "GPS 坐标" -> "31.••° N  121.••° E";
                case "设备型号" -> "Camera •••";
                case "拍摄时间" -> "2026-••-••";
                default -> "••••••";
            };
            details.getChildren().add(line(c,gap(),label(i.source==null?value:"已检出","muted")));
        }
        Region spacer = new Region();
        VBox.setVgrow(spacer,Priority.ALWAYS);
        preview.setMaxWidth(Double.MAX_VALUE);
        details.getChildren().addAll(spacer,label(i.source==null?"仅模拟清理，不写入磁盘":"仅生成副本，原件保持不变","muted"),preview);
    }
    final Map<Item,Metadata.Scan> scans = new IdentityHashMap<>();
    <T> void runJob(String title, java.util.concurrent.Callable<T> action, java.util.function.Consumer<T> done) {
        Parent root = window.getScene().getRoot();
        root.setDisable(true);
        count.setText(title+"…");
        javafx.concurrent.Task<T> task = new javafx.concurrent.Task<>() {
            protected T call() throws Exception { return action.call(); }
        };
        task.setOnSucceeded(e -> {
            root.setDisable(false);
            refresh();
            done.accept(task.getValue());
        });
        task.setOnFailed(e -> {
            root.setDisable(false);
            refresh();
            dialog("操作未完成",Objects.toString(task.getException().getMessage(),"文件处理失败"),false);
        });
        Thread.startVirtualThread(task);
    }
    void scan(Item i) {
        runJob("正在检测",()->Metadata.scan(i.source.toPath()),result->{
            selected = new Item(i.name,i.size,i.source,result.fields());
            scans.put(selected,result);
            items.set(items.indexOf(i),selected);
            filter.setValue("全部风险");
            refresh();
        });
    }
    public void start(Stage stage) {
        window = stage;
        SVGPath logo = new SVGPath();
        logo.setContent("M0 5 L15 0 L30 5 V16 Q29 26 15 33 Q1 26 0 16 Z M6 15 L13 22 L25 10 L22 7 L13 16 L9 12 Z");
        logo.setStyle("-fx-fill:#19caaa");
        HBox bar = line(logo,label("净迹  MetaTrace","brand"),gap(),label("本地工作台     /     本地版  0.2","light"));
        bar.getStyleClass().add("bar");
        Button open = button("＋  添加文件","primary",()->{
            FileChooser chooser = new FileChooser();
            chooser.getExtensionFilters().add(new FileChooser.ExtensionFilter("文档和照片","*.docx","*.xlsx","*.pptx","*.pdf","*.jpg","*.jpeg","*.JPG","*.JPEG"));
            add(chooser.showOpenMultipleDialog(stage));
        });
        HBox heading = line(label("元数据检查","heading"),gap(),button("重置演示","link",this::sample),open);
        HBox drop = line(label("拖放文件到这里","bold"),label("DOCX  /  XLSX  /  PPTX  /  PDF  /  JPEG","muted"));
        drop.setAlignment(Pos.CENTER);
        drop.getStyleClass().add("drop");
        drop.setOnDragOver(e->{if(e.getDragboard().hasFiles()) e.acceptTransferModes(TransferMode.COPY); e.consume();});
        drop.setOnDragDropped(e->{add(e.getDragboard().getFiles());e.setDropCompleted(true);e.consume();});
        filter.getItems().addAll("全部风险","高风险","中风险","低风险","未命中","待检测");
        filter.setOnAction(e->refresh());
        search.setPromptText("搜索文件名");
        search.setPrefWidth(155);
        search.textProperty().addListener((o,a,b)->refresh());
        ScrollPane scroll = new ScrollPane(rows);
        scroll.setFitToWidth(true);
        VBox.setVgrow(scroll,Priority.ALWAYS);
        VBox list = new VBox(14,line(label("文件队列","title"),gap(),search,filter),scroll,count);
        list.getStyleClass().add("panel");
        details.getStyleClass().add("panel");
        details.setPrefWidth(354);
        details.setMinWidth(354);
        list.setMinWidth(0);
        HBox.setHgrow(list,Priority.ALWAYS);
        HBox body = new HBox(18,list,details);
        VBox.setVgrow(body,Priority.ALWAYS);
        VBox main = new VBox(18,heading,drop,body);
        main.setPadding(new Insets(24,32,28,32));
        BorderPane root = new BorderPane(main,bar,null,null,null);
        Scene scene = new Scene(root,1080,745);
        scene.getStylesheets().add(getClass().getResource("/theme.css").toExternalForm());
        sample();
        stage.setScene(scene);
        stage.setMinWidth(982);
        stage.setMinHeight(690);
        stage.setTitle("净迹 · 文件元数据清理与风险监测平台");
        stage.show();
    }
    public static void main(String[] args) { launch(args); }
}
