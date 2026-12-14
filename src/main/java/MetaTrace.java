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
        if (files == null || files.isEmpty()) return;
        int skipped = 0;
        for (File f : files) {
            if (!f.isFile() || !f.getName().matches("(?i).+\\.(docx|xlsx|pptx|pdf|jpe?g)") ||
                items.stream().anyMatch(i -> f.equals(i.source))) { skipped++; continue; }
            items.removeIf(x->x.source==null);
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
        long waiting=items.stream().filter(i->i.fields==null).count();
        long high=items.stream().filter(i->i.risk().equals("高风险")).count();
        count.setText("显示 "+visible.size()+" / "+items.size()+" 个文件     ·     待检测 "+waiting+"     ·     高风险 "+high);
        rows.getChildren().clear();
        if (visible.isEmpty()) rows.getChildren().add(label("没有匹配的文件","empty"));
        for (Item i : visible) {
            String ext = i.name.substring(i.name.lastIndexOf('.')+1).toUpperCase(Locale.ROOT);
            Label icon = label(ext,"file");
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
        boolean empty = items.isEmpty();
        home.setVisible(empty);
        desk.setVisible(!empty);
        reset.setVisible(!empty);
        reset.setText(items.stream().anyMatch(x->x.source==null)?"退出演示":"清空队列");

    }
    final Map<Item,Set<String>> excluded = new WeakHashMap<>();
    void inspect() {
        details.getChildren().clear();
        Item i = selected;
        if (i == null) { details.getChildren().add(label("选择文件查看详情","muted")); return; }
        details.getChildren().addAll(line(label("风险详情","title"),gap(),button("移除","link",()->{items.remove(i);scans.remove(i);refresh();})),
            label(i.name,"filename"),new Separator());
        if (i.fields == null || i.fields.isEmpty()) {
            Label hint = label(i.fields == null ? "检测文件级元数据。结果仅保存在本机，不检查正文、批注或附件。":"未命中当前规则。请另行检查正文、批注和附件。","muted");
            hint.setWrapText(true);
            details.getChildren().add(hint);
            if(i.fields==null) {
                Button scanButton=button("开始检测","primary",()->scan(i));
                scanButton.setMaxWidth(Double.MAX_VALUE);
                Region space=new Region();
                VBox.setVgrow(space,Priority.ALWAYS);
                details.getChildren().addAll(space,scanButton);
            }
            return;
        }
        Set<String> skip = excluded.computeIfAbsent(i,key->new HashSet<>());
        Label summary=label("","muted");
        Button toggle=new Button();
        toggle.getStyleClass().add("link");
        details.getChildren().add(line(summary,gap(),toggle));
        List<CheckBox> checks = new ArrayList<>();
        Button preview = button(i.source==null?"模拟清理":"生成清理副本","primary",()->{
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
        Runnable update = () -> {
            int n=checks.size()-skip.size();
            summary.setText("已选 "+n+" / "+checks.size()+" 个字段");
            toggle.setText(skip.isEmpty()?"取消全选":"全选");
            preview.setDisable(n==0);
            preview.setText((i.source==null?"模拟清理":"生成清理副本")+"  ·  "+n+" 项");
        };
        toggle.setOnAction(e->{
            boolean all=!skip.isEmpty();
            skip.clear();
            if(!all) skip.addAll(i.fields);
            checks.forEach(c->c.setSelected(all));
            update.run();
        });
        for (String f : i.fields) {
            CheckBox c = new CheckBox(f);
            checks.add(c);
            c.setSelected(!skip.contains(f));
            c.setOnAction(e -> {
                if(c.isSelected()) skip.remove(f);
                else skip.add(f);
                update.run();
            });
            String value = switch(f) {
                case "GPS 坐标" -> "31.••° N  121.••° E";
                case "设备型号" -> "Camera •••";
                case "拍摄时间" -> "2026-••-••";
                default -> "••••••";
            };
            details.getChildren().add(line(c,gap(),label(i.source==null?value:"已检出","muted")));
        }
        update.run();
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
        var mark = shape("M1 7 L16 0 L31 7 L16 15 Z M1 13 L16 21 L31 13 V19 L16 27 L1 19 Z","#93a6ff");
        reset = button("清空队列","link",()->{
            if(items.stream().anyMatch(i->i.source!=null) && !dialog("清空文件队列？","仅移除列表记录，磁盘文件保持不变。",true)) return;
            scans.clear();
            items.clear();
            refresh();
        });
        HBox bar = line(mark,label("MetaTrace","brand"),label("净迹","muted"),gap(),reset);
        bar.getStyleClass().add("bar");
        Button choose=button("选择文件","primary",this::chooseFiles);
        choose.setPrefWidth(200);
        Button demo=button("使用示例体验  →","link",this::sample);
        VBox welcome=new VBox(15,art(),label("将文件拖到这里","heading"),
            label("检查照片定位、作者和设备信息，清理后另存为副本。","sub"),choose,demo);
        VBox.setMargin(choose,new Insets(17,0,0,0));
        welcome.setAlignment(Pos.CENTER);
        welcome.setMaxSize(750,490);
        welcome.getStyleClass().add("zone");
        home=new StackPane(welcome);
        home.setPadding(new Insets(30,60,30,60));
        filter.getItems().addAll("全部风险","高风险","中风险","低风险","未命中","待检测");
        filter.getSelectionModel().selectFirst();
        filter.setOnAction(e->refresh());
        search.setPromptText("搜索文件名");
        search.setPrefWidth(160);
        search.textProperty().addListener((o,a,b)->refresh());
        ScrollPane scroll = new ScrollPane(rows);
        scroll.setFitToWidth(true);
        VBox.setVgrow(scroll,Priority.ALWAYS);
        VBox list = new VBox(16,line(label("文件队列","title"),gap(),search,filter),scroll,count);
        list.getStyleClass().add("panel");
        details.getStyleClass().add("panel");
        details.setPrefWidth(360);
        details.setMinWidth(360);
        details.setMinHeight(0);
        list.setMinWidth(0);
        HBox.setHgrow(list,Priority.ALWAYS);
        HBox body = new HBox(18,list,details);
        VBox.setVgrow(body,Priority.ALWAYS);
        desk=new VBox(22,line(label("元数据检查","heading"),gap(),button("＋  添加文件","primary",this::chooseFiles)),body);
        desk.setPadding(new Insets(22,34,18,34));
        HBox footer=line(shape("M0 4 A4 4 0 1 1 8 4 A4 4 0 1 1 0 4","#62dbc2"),
            label("仅在本机处理","muted"),gap(),label("DOCX    XLSX    PPTX    PDF    JPEG","muted"));
        footer.setPadding(new Insets(14,36,22,36));
        BorderPane root = new BorderPane(new StackPane(home,desk),bar,null,footer,null);
        root.setOnDragOver(e->{
            if(e.getDragboard().hasFiles()) {
                e.acceptTransferModes(TransferMode.COPY);
                root.setStyle("-fx-border-color:#99afff; -fx-border-width:2;");
            }
            e.consume();
        });
        root.setOnDragExited(e->root.setStyle(""));
        root.setOnDragDropped(e->{
            root.setStyle("");
            add(e.getDragboard().getFiles());
            e.setDropCompleted(true);
            e.consume();
        });
        Scene scene = new Scene(root,1100,750);
        scene.getStylesheets().add(getClass().getResource("/theme.css").toExternalForm());
        refresh();
        stage.setScene(scene);
        stage.setMinWidth(990);
        stage.setMinHeight(720);
        stage.setTitle("净迹 · MetaTrace");
        stage.show();
    }

    StackPane home;
    VBox desk;
    Button reset;

    void chooseFiles() {
        FileChooser chooser = new FileChooser();
        chooser.getExtensionFilters().add(new FileChooser.ExtensionFilter("文档和照片",
            "*.docx","*.xlsx","*.pptx","*.pdf","*.jpg","*.jpeg","*.JPG","*.JPEG","*.PDF","*.DOCX","*.XLSX","*.PPTX"));
        add(chooser.showOpenMultipleDialog(window));
    }

    SVGPath shape(String path,String color) {
        SVGPath svg=new SVGPath();
        svg.setContent(path);
        svg.setStyle("-fx-fill:"+color+";");
        return svg;
    }

    Group art() {
        var folder=shape("M30 43 Q30 33 40 33 H81 L98 47 H174 Q184 47 184 57 V130 H30 Z",
            "linear-gradient(to bottom right,#a8beff,#4755d4)");
        var page=shape("M59 18 H139 L158 37 V115 H59 Z","#d9e3ff");
        var fold=shape("M139 18 V37 H158 Z M76 48 H139 V54 H76 Z M76 63 H119 V69 H76 Z","#9aabec");
        var cover=shape("M23 79 Q22 70 32 70 H184 Q194 70 192 80 L183 132 Q182 141 172 141 H43 Q33 141 32 131 Z",
            "linear-gradient(to bottom right,#96cfff,#686df8 64%,#8c69e3)");
        cover.setStroke(javafx.scene.paint.Color.web("#bccaff"));
        var tick=shape("M87 95 L107 87 L127 95 V106 Q127 121 107 130 Q87 121 87 106 Z M95 106 L104 115 L119 100 L116 97 L104 109 L98 103 Z","#f2f6ff");
        var stars=shape("M187 0 Q189 15 203 17 Q189 19 187 34 Q185 19 171 17 Q185 15 187 0 M10 39 Q11 49 20 50 Q11 51 10 61 Q9 51 0 50 Q9 49 10 39 M211 95 L215 100 L211 105 L207 100 Z","#aac6ff");
        return new Group(folder,page,fold,cover,tick,stars);
    }
    public static void main(String[] args) { launch(args); }
}
