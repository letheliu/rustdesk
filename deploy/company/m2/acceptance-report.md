# M2 品牌客户端验收报告

- 测试日期：2026-12-23
- 验收机：`WIN-LQBTQ6I70BH`（Windows 10.0.26300 x64，管理员 PowerShell），装完卸载并恢复官方 RustDesk
- 安装包：`rustdesk-1.5.5-x86_64.msi`（GitHub Actions run `51131967977`，head `13fa3a7bc`），26801870 B，SHA-256 `5e4feb5422a930c43acaf98b56602ca906a068e3a8cb2f25ca637c2c2c346ed8`，未签名（NotSigned）
- 验签公钥：`FTsXDmo9aSNAGWB/F1GvRrX0E1eNrUEasjuz/wC6etk=`（`src/common.rs` `read_custom_client` 的 `const KEY`）
- `custom.txt` SHA-256：`cdb2ae803ea0263b9bf956b484113d631fb48cb2ef5cf651c7a401422ab1a2ff`（与 workflow pin、`https://desk.zoomer.top/downloads/custom-client.txt` 一致；随 MSI 安装到 `C:\Program Files\HHJCDesk\custom.txt`）
- 上一包 run `51045332964`（`91b5dfb0d`）因预编译 `printer_driver_adapter.dll` 用内置上游公钥验签我方 `custom.txt` 失败而在 `--server` 启动 ~160 ms 后 `exit(3)`，已由 `13fa3a7bc` 对齐 DLL 公钥修复并以本包复验（见下节）

## M2 验收项

| 项 | 结果 | 证据 |
|---|---|---|
| 全新安装后零配置指向服务器 | 通过 | 装机脚本 exit 0（`1/6 install` → `2/6 wait for the installed client and service` → `3/6 verify the locked custom client options` → `4/6 set permanent password` → `5/6 read device id` → `6/6 enroll device` → `OK: device id 501167755 enrolled; result written to C:\ProgramData\HHJC\enroll-result.json`）；`--option custom-rendezvous-server` = `desk.zoomer.top`，`--option api-server` = `https://desk.zoomer.top`，`--option key` 长度 44（不记录明文）；`--version` = `1.5.5` |
| UI/CLI 无法修改服务器与 Key（SEC-04） | 通过 | `--option custom-rendezvous-server evil.example`、`--option key AAAA` 均无输出/被拒；篡改后仍 `desk.zoomer.top`、key 长度 44 |
| 禁止修改 ID | 通过 | `--set-id 111222333` → `Changing ID is disabled!` |
| direct-server 关闭（SEC-02） | 通过 | `--option direct-server` = `N`；TCP 21116/21117/21118/21119 均无 Listen（HHJCDesk 进程无 TCP 监听） |
| enable-lan-discovery 关闭（SEC-03） | 通过 | `--option enable-lan-discovery` = `N` |
| 设备密码 ≥16 位随机（SEC-05） | 通过 | mock 接收器记录：`pwd_len=24`，大写/小写/数字/符号四类字符均为 True（不记录明文） |
| 设备密码成功入库 | 通过（mock 接收器）/待 M3 真实入库 | mock 接收器 `token_present=true`、`token_length=22`、`id=501167755`、`hostname=WIN-LQBTQ6I70BH`；`--get-id` = `501167755` 与入库 id 一致；`C:\ProgramData\HHJC\enroll-result.json` 含 `enrolled_at`、`id`、`hostname`、`enroll_url`、`password_set=true`，无密码字段 |

装机脚本实测输出：

```text
== 1/6 install
== 2/6 wait for the installed client and service
== 3/6 verify the locked custom client options
== 4/6 set permanent password
== 5/6 read device id
== 6/6 enroll device
OK: device id 501167755 enrolled; result written to C:\ProgramData\HHJC\enroll-result.json
install-script exit=0
```

## 崩溃修复复验（printer_driver_adapter.dll 公钥对齐）

- 上一包现象：`HHJCDesk.exe --server` 启动约 160 ms 后以退出码 3 静默退出（stderr 为空），服务每 300 ms 重建进程。
- 根因：上游预编译的 `printer_driver_adapter.dll`（workflow 从上游 release 下载，Rust 1.84.1 编译）自己也读 exe 同目录 `custom.txt`，但用 DLL 里写死的**上游公钥** `5Qbwsde…` 验签；验签失败时调用 `exit(3)` 直接结束 `--server` 进程。本 fork 把 `src/common.rs` 的 `const KEY` 换为我方公钥后，品牌客户端的 `custom.txt` 必然被该 DLL 判失败。官方 1.5.5 目录放乱码 `custom.txt` 同样复现，属上游同款缺陷。
- 定位证据：在 `ntdll!RtlExitUserProcess` / `NtTerminateProcess` 打断点抓到调用栈 `RtlExitUserProcess(3)` ← `kernel32!ExitProcess` ← `printer_driver_adapter.dll` 多帧；形态矩阵（不存在 / 目录 / 非法 UTF-8 → 存活；空文件 / 乱码 / 合法签名 → 退出码 3）与「DLL 读到合法 UTF-8 后验签失败」完全吻合。
- 修复（`13fa3a7bc`）：构建期 `Align printer driver adapter custom client key` 步骤运行 `deploy/company/m2/tools/patch_printer_adapter.py`，把 `printer_driver_adapter.dll` 中唯一一处 44 字节上游公钥替换为 `src/common.rs` 的 `const KEY`；fork 源码不改（仍只有 `src/common.rs` 一处）。构建日志：`rustdesk\printer_driver_adapter.dll: patched`。
- 本包复验：安装后 `C:\Program Files\HHJCDesk\printer_driver_adapter.dll` SHA-256 = `822a77d7bb4db89941919221c7341eae8da3a84ccc0600ffb765275d1c310ce6`（= 上游 DLL 替换公钥后的哈希），`custom.txt` SHA-256 同上；服务 `HHJCDesk` = Running；`--server` 进程（pid 21540，18:29:20 创建）在间隔 20 秒的两次快照中 PID 不变、无重建；SYSTEM 档案日志（`C:\Windows\ServiceProfiles\LocalService\AppData\Roaming\HHJCDesk\log\server`）18:29:20 仅一条 `start --server`，随后 NAT 测试 `ASYMMETRIC`、`register_pk`、hwcodec 配置、`permanent-password updated` 并持续写入至 18:30:00，无循环重启。

## 已知限制

- 安装包未做 Authenticode 签名，SmartScreen 会提示「未知发布者」。
- 真实 `POST /api/enroll` 入库端点属于 M3，本报告用本地 mock 接收器验证请求契约（`X-Enroll-Token` + `{id, hostname, password}`）；M3 上线后需回归一次「设备密码成功入库」。
- 上游缺陷遗留：安装目录里的 `custom.txt` 若被篡改为可读 UTF-8 但验签不通过（乱码、空文件），`printer_driver_adapter.dll` 仍会让 `--server` 以退出码 3 退出（官方 1.5.5 同样如此）；恢复正确 `custom.txt` 或重装 MSI 即恢复。
- 同机与官方 RustDesk 共存前置条件：两者都监听 21116 等端口，验收前需先停官方 `RustDesk` 服务；验收结束后已停止本客户端并恢复官方服务。
- `printer service init failed: Failed to init printer driver` 属预期（品牌名下未安装打印机驱动，DLL 正常返回失败且不影响服务），不阻塞远程桌面功能。
- 安装包文件名沿用上游命名 `rustdesk-1.5.5-x86_64.msi`；图标保持上游约定。

## 清理

- 已卸载 HHJCDesk MSI（`msiexec /x {8054ABF2-8F5C-4B65-8356-006D1DB6874B} /qn /norestart`，exit 0）：`C:\Program Files\HHJCDesk\` 目录、`HHJCDesk` 服务、`HKLM\SOFTWARE\HHJCDesk\InstallState\HHJCDesk` 均不存在。
- 官方 RustDesk 已恢复：`RustDesk` 服务 Running（`--service` + `--server` 进程），`--get-id` = `91773776`，`--version` = `1.5.5`，TCP 21118 无监听。
- 保留证据：`C:\ProgramData\HHJC\enroll-result.json`、`%TEMP%\enroll-ct-fix-20261223.jsonl`；`%APPDATA%\HHJCDesk\`、`C:\Windows\ServiceProfiles\LocalService\AppData\Roaming\HHJCDesk\` 为运行数据残留，按需要可清理。
