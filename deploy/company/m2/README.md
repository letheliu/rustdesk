# M2 品牌客户端（HHJCDesk）运维手册

本目录是 M2「品牌客户端」的全部产物：签名密钥工具、`custom.txt` 预置配置、Windows x64 构建 workflow、静默装机脚本与验收记录。设计见 `docs/superpowers/specs/2026-12-20-品牌客户端与员工账号体系-design.md` §3.2 与 SEC-02/03/04/05。

## 目录结构

| 路径 | 作用 |
|---|---|
| `custom-client.config.json` | 待签名 JSON（`__HBBS_KEY__` 占位符，真实 Key 不写进仓库） |
| `tools/gen_keypair.py` | 生成 ed25519 签名私钥（仓外）并打印公钥 base64 |
| `tools/sign_custom_client.py` | 签名配置生成 `custom.txt`（`base64(sig‖payload)`）并自校验 |
| `tools/test_sign_custom_client.py` | 签名工具单测 |
| `tools/extract_company_workflow.py` | 从上游 `flutter-build.yml` 抽 Windows 作业，生成 `.github/workflows/company-m2-windows.yml` |
| `tools/patch_printer_adapter.py` | 构建期把预编译 `printer_driver_adapter.dll` 内置的上游公钥换成 fork 公钥（见第 4 节） |
| `tools/test_patch_printer_adapter.py` | 上述补丁工具单测 |
| `tools/mock_enroll_server.py` | 本地 `POST /api/enroll` 接收器（M3 前的验收用） |
| `install/Install-HHJCDesk.ps1` | 静默安装 + 锁定校验 + 设随机密码 + 取 ID + enroll |
| `acceptance-report.md` | 真机验收记录（SEC-02/03/04/05 证据） |

## 1. 验签密钥

- 私钥：`D:\MyProjects\company-keys\hhjc-desk-custom-client-ed25519.pem`（只在签名机上；`icacls` 仅当前用户可读；不入库、不进安装包、不上传服务器）。
- 公钥：`FTsXDmo9aSNAGWB/F1GvRrX0E1eNrUEasjuz/wC6etk=`，硬编码在 `src/common.rs` 的 `read_custom_client`（`const KEY`）。
- **换密钥流程**：`gen_keypair.py --out <新路径>` → 改 `src/common.rs` 的 `KEY` → 用新私钥重签 `custom.txt` → 上传 `https://desk.zoomer.top/downloads/custom-client.txt` → 更新 workflow 里的 SHA-256 pin（见第 3 节）→ push 触发重建 → 已装设备全部换包重装。
- 私钥丢失或泄露：按上面流程整体换密钥并重装全部设备（旧安装包会因验签失败回退到未锁定配置，须视为失效）。

## 2. 签名与托管 `custom.txt`

```powershell
cd D:\MyProjects\rustdesk
python deploy\company\m2\tools\sign_custom_client.py `
  --config deploy\company\m2\custom-client.config.json `
  --key D:\MyProjects\company-keys\hhjc-desk-custom-client-ed25519.pem `
  --hbbs-key '6o5uxz6CKm7pa9UDaeOFuKBaPkU6SRLGPVsD+lDsEcw=' `
  --out deploy\company\m2\.out\custom-client.txt `
  --print-public-key
(Get-FileHash deploy\company\m2\.out\custom-client.txt -Algorithm SHA256).Hash.ToLower()
```

`--hbbs-key` 的值取自 gen 上 hbbs 数据目录的公钥文件 `/var/lib/rustdesk/data/id_ed25519.pub`（`sudo -n cat ...` 取回后作为参数传入，不入库）。`.out/` 已 gitignore。

上传到 gen（宝塔站点 `desk.zoomer.top` 根目录为 `/www/wwwroot/desk.zoomerai.cloud`）：

```powershell
& 'C:\Program Files\Git\bin\bash.exe' -lc 'cd /d/MyProjects/rustdesk/deploy/company/m2/.out && ssh -o BatchMode=yes gen "sudo -n mkdir -p /www/wwwroot/desk.zoomerai.cloud/downloads && sudo -n tee /www/wwwroot/desk.zoomerai.cloud/downloads/custom-client.txt >/dev/null && sudo -n chmod 644 /www/wwwroot/desk.zoomerai.cloud/downloads/custom-client.txt" < custom-client.txt'
```

验证外网可取且与本地哈希一致：

```powershell
curl.exe -sS -o NUL -w "%{http_code} %{content_type}\n" https://desk.zoomer.top/downloads/custom-client.txt
curl.exe -sS https://desk.zoomer.top/downloads/custom-client.txt -o $env:TEMP\dl-custom.txt
(Get-FileHash $env:TEMP\dl-custom.txt -Algorithm SHA256).Hash.ToLower()
```

当前 pin 的哈希：`cdb2ae803ea0263b9bf956b484113d631fb48cb2ef5cf651c7a401422ab1a2ff`（`app-name: HHJCDesk`）。

## 3. 配置项含义

`custom.txt` 的 JSON 结构（实现细节）：

- 顶层字符串键进入 `HARD_SETTINGS`，只用于 `disable-settings`、`conn-type` 等硬标志，**不参与 `Config::get_option`**，所以服务器 / Key / api-server 不能放顶层。
- `override-settings` 进入 `OVERWRITE_SETTINGS` / `OVERWRITE_LOCAL_SETTINGS`，是锁定层：`get_option` 优先取它，`set_option` 拒绝保存——即「UI 与 `--option` 都改不动」。
- `default-settings` 只是默认值，用户可改。

`custom-client.config.json` 各键：

| 键 | 值 | 说明 |
|---|---|---|
| `app-name` | `HHJCDesk` | 界面显示名；同时决定 Windows 服务名、注册表键、安装目录与 exe 名（见第 4 节） |
| `custom-rendezvous-server` | `desk.zoomer.top` | hbbs 地址（信任项，锁定） |
| `key` | `__HBBS_KEY__` → M1 的 hbbs 公钥 | 会话加密 Key（信任项，锁定） |
| `api-server` | `https://desk.zoomer.top` | M3 API 地址（信任项，锁定） |
| `enable-udp-punch` / `enable-tcp-punch` | `Y` | M1 实测公司出口放行出站 UDP 21116，打开打洞降低中继 |
| `enable-ipv6-punch` | `N` | 公司网络无 IPv6 |
| `direct-server` | `N` | SEC-02：关闭 21118 直连监听 |
| `enable-lan-discovery` | `N` | SEC-03：关闭同网段发现 |
| `disable-change-id` | `Y` | 禁止在 UI / `--set-id` 改 ID |
| `enable-check-update` / `allow-auto-update` | `N` | 关闭自动更新，避免官方更新包覆盖本公司构建与验签公钥 |

## 4. 构建（GitHub Actions）

```powershell
python deploy\company\m2\tools\extract_company_workflow.py --custom-txt-sha256 <当前 custom.txt 的 SHA-256>
git add .github/workflows/company-m2-windows.yml && git commit -m "ops(m2): ..."
git push origin company/m2-client
```

- workflow 只建 Windows x64 一个平台；`env` 里 `UPLOAD_ARTIFACT: "true"`、`PUBLISH_UPDATE_METADATA: "false"`、`SIGN_BASE_URL: "-2"` 让上游的签名 / 发布步骤全部跳过（本机无 Authenticode 证书）。
- **品牌名必须在构建期写死**（`custom.txt` 的 `app-name` 只改运行时显示）：注入步骤把 `./rustdesk/rustdesk.exe` 改名为 `HHJCDesk.exe`，`Build msi` 用 `preprocess.py --arp -d ../../rustdesk --app-name HHJCDesk` 打 MSI。因此安装后是：安装目录 `C:\Program Files\HHJCDesk\`、exe `HHJCDesk.exe`、服务名 `HHJCDesk`、注册表 `HKLM\Software\HHJCDesk\InstallState\HHJCDesk`、配置目录 `%APPDATA%\HHJCDesk\`。这两处名字必须与 `custom-client.config.json` 的 `app-name` 完全一致，否则运行时找不到安装状态（`--option` / `--password` / `--set-id` 会报 `Installation and administrative privileges required!`）。
- 构建前会自动下载 `https://desk.zoomer.top/downloads/custom-client.txt`、核对 SHA-256 后复制到 `./rustdesk/custom.txt`，随 MSI 安装到程序目录。
- 上游预编译的 `printer_driver_adapter.dll` 自己也读 exe 同目录的 `custom.txt`，但用的是写死在 DLL 里的上游公钥；验签失败时它会 `exit(3)` 直接杀掉 `--server` 进程（官方 1.5.5 放一个乱码 `custom.txt` 也复现）。构建里的 `Align printer driver adapter custom client key` 步骤调用 `patch_printer_adapter.py`，把 DLL 里的 44 字节公钥替换成 `src/common.rs` 的 `const KEY`；换密钥时无需改这一步，重新生成 workflow 即可。
- 上游的更新模板（`Build pre-built MSI template` / `Upload unsigned msi template`）、自解压安装包（`Build self-extracted executable`）与 `Publish Release` 步骤在本 workflow 里固定 `if: ${{ false }}`：M2 只交付 MSI 产物。
- 查看与等待：`gh run list -R letheliu/rustdesk --branch company/m2-client`，`gh run watch -R letheliu/rustdesk <run-id> --exit-status`。首次构建约 30–60 分钟（含 vcpkg 编译）。
- 如果 fork 的 Actions 未启用：在 <https://github.com/letheliu/rustdesk/actions> 点启用，再推一个空提交触发（`git commit --allow-empty -m "ops(m2): trigger company m2 windows build" && git push`）。
- 产物下载：`gh run download <run-id> -R letheliu/rustdesk -n hhjc-desk-windows-x64-msi -D <目录>`。MSI 文件名为上游命名 `rustdesk-1.5.5-x86_64.msi`（包内 Product 是 `HHJCDesk`）。
- 上游更新后：重跑 `extract_company_workflow.py --custom-txt-sha256 <sha>` 即可基于新版 `flutter-build.yml` 重新生成（若上游改了步骤名，脚本会报 marker not found，按新文件名调整 marker）。

## 5. 装机与卸载

在目标机**管理员 PowerShell** 中运行：

```powershell
powershell.exe -NoProfile -ExecutionPolicy Bypass -File Install-HHJCDesk.ps1 `
  -InstallerPath C:\path\to\rustdesk-1.5.5-x86_64.msi `
  -EnrollToken <本批次装机令牌>
```

- 默认 `-EnrollUrl https://desk.zoomer.top/api/enroll`；脚本只接受 https，`-AllowInsecureHttp` 仅允许回环地址（本地 mock 验收用）。
- 步骤：`msiexec /i ... /qn`（已安装则跳过）→ 等 `HHJCDesk` 服务 Running（≤180 秒）→ 核对锁定项（`custom-rendezvous-server`、`api-server`、`key` 非空、`direct-server=N`、`enable-lan-discovery=N`）→ `--password <24 位强随机>` 必须输出 `Done!` → `--get-id` → `POST /api/enroll`。
- 请求契约（M3 必须实现）：头 `X-Enroll-Token: <装机令牌>`，JSON `{"id":"<ID>","hostname":"<主机名>","password":"<设备密码>"}`，2xx 视为入库成功；脚本最多重试 3 次。
- 结果写到 `C:\ProgramData\HHJC\enroll-result.json`（`enrolled_at`、`id`、`hostname`、`enroll_url`、`password_set`），**不含密码**；设备密码只在内存里交给 API。
- 可重跑：已安装时跳过安装，重新生成密码并重新 enroll（旧密码随即失效）。
- 装机令牌：预共享、按批次签发与轮换，不入库/不写进安装包；M3 负责校验与作废。
- 卸载：`msiexec.exe /x C:\path\to\rustdesk-1.5.5-x86_64.msi /qn /norestart`（确认无残留服务 `HHJCDesk`）。`C:\ProgramData\HHJC\`、`%APPDATA%\HHJCDesk`、`%LOCALAPPDATA%\HHJCDesk` 可能保留，按需清理。
- 本地验收可用 mock 接收器：`python deploy\company\m2\tools\mock_enroll_server.py 8899 <日志.jsonl>`，脚本加 `-EnrollUrl http://127.0.0.1:8899/api/enroll -AllowInsecureHttp`。

## 6. 已知限制

- 安装包未做 Authenticode 签名：SmartScreen 会提示「未知发布者」。
- 自动更新已关闭（`enable-check-update=N`、`allow-auto-update=N`），升级方式 = 换新 MSI 重新装机。
- 真实 `POST /api/enroll` 入库端点属于 M3；M2 只用 mock 接收器验收请求契约，M3 上线后需回归一次「设备密码成功入库」。
- M2 只交付 MSI；不产出上游的自解压 EXE 安装包（其打包脚本硬编码 `rustdesk.exe`，与品牌名不一致）。
- 品牌化只覆盖服务名 / 注册表 / 安装目录 / exe 名 / 界面显示名；图标与安装包文件名保持上游约定（安装包文件名仍是 `rustdesk-1.5.5-x86_64.msi`），且不再装入 `C:\Program Files\RustDesk`。
- 应用名 `HHJCDesk` 无空格（上游 `preprocess.py` 以 `shell=True` 无引号调用 `<app-name>.exe`，带空格会构建失败）；安装目录为 `C:\Program Files\HHJCDesk\`，与已装官方 RustDesk 互不覆盖。
- 服务端 hbbs Key 泄露的处置不在本目录（见 M1 手册）。
- 上游缺陷：安装目录里的 `custom.txt` 若是可读 UTF-8 但验签不通过（乱码、空文件、被篡改），`printer_driver_adapter.dll` 会让 `--server` 以退出码 3 静默退出（服务每 300ms 重建，看起来像服务起不来）。恢复正确 `custom.txt` 或重装 MSI 即可；此行为不属于本公司品牌构建引入。

## 7. 排障

- 服务未起来：`sc query HHJCDesk`、`Get-Content "%APPDATA%\HHJCDesk\log.txt" -Tail 50`（或 `C:\Windows\System32\config\systemprofile\AppData\Roaming\HHJCDesk\log`）。
- MSI 安装成功但 `--option` 报 `Installation and administrative privileges required!`：看 exe 与注册表名是否对得上——`HKLM\Software\HHJCDesk\InstallState\HHJCDesk` 的 `InstallLocation` 必须是 `C:\Program Files\HHJCDesk\`，且该目录下有 `HHJCDesk.exe`；若 MSI 是用默认 `--app-name RustDesk` 打的就会错位，用生成器重建 workflow。
- `--option` 返回空：确认以管理员运行且服务已 Running（`--option` 需要已安装 + 管理员）。
- enroll 失败：检查 `-EnrollUrl` 是否 https、装机令牌是否有效、gen 上 `/api/` 反代是否可达（M3 部署前 502 属预期）。

## 8. 证据索引

- `acceptance-report.md`：M2 验收项与 SEC-02/03/04/05 的实测输出（装/卸、篡改尝试、密码强度统计、mock enroll 记录）。
