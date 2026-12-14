# 净迹 MetaTrace

JavaFX 桌面端 v0.4，在本机检测文件级元数据，按勾选项生成复检通过的副本。

![导入首页](home.png)

![桌面界面](preview.png)

## 运行

使用 JDK 21 或 23、Maven 3.9，在项目根目录执行 `mvn test` 和 `mvn javafx:run`。首次运行需联网下载依赖。JPEG 处理还需在 PATH 中安装 ExifTool，macOS 可用 `brew install exiftool`。

添加文件，选中队列中的本地文件，点击「开始检测」，勾选要移除的字段并确认。输出与原件同目录，文件名附加 _clean，重名时追加编号。演示样本仅在内存中模拟清理。

| 格式 | 当前检查范围 |
| --- | --- |
| DOCX、XLSX、PPTX | 标准 docProps 路径中的作者、最后修改者、公司、MachineName、ComputerName |
| PDF | 文档信息字典及文档级 XMP 中的作者和生成软件 |
| JPEG | EXIF GPS、设备型号、作者、拍摄时间及部分 XMP 对应项 |

复检仅核对上述字段类别，不保证删除所有元数据。请使用测试副本试用，导出后核对内容和版式。正文、修订、附件、嵌入图片与非标准属性不在范围内。暂不支持加密和签名文档。

当前支持多选导入、逐个检测和清理。批量执行、取消、Web 后端、账号权限和同步尚未实现。详见[需求](需求.md)。

## Web 管理端

双击根目录的「管理端.html」即可离线体验 Vue 管理端。所有任务、账号和统计均为模拟数据。可切换时间范围、按状态筛选、搜索任务、查看详情、导出 CSV 和编辑演示规则。规则仅在当前页面生效，未连接客户端或后端。

![管理端预览](web-preview.png)

使用 Node.js 22.12+ 进入 web 目录，执行 `npm ci` 和 `npm run dev`。执行 `npm run build` 进行类型检查并生成 dist/index.html，更新离线版时将该文件复制为根目录的「管理端.html」。
