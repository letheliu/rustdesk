#!/usr/bin/env python3
"""Build .github/workflows/company-m2-windows.yml from upstream flutter-build.yml.

Keeps the fork diff additive: the upstream workflow stays untouched, we copy the
Windows job and trim it to x64 with signing disabled and an extra custom.txt
injection step.
"""
import argparse
import re
from pathlib import Path

SOURCE = Path(".github/workflows/flutter-build.yml")
TARGET = Path(".github/workflows/company-m2-windows.yml")
UPLOAD_ARTIFACT = "actions/upload-artifact@043fb46d1a93c77aae656e7c1c64a875d1fc6a0a"
DOWNLOAD_ARTIFACT = "actions/download-artifact@3e5f45b2cfb9172054b4087a40e8e0b5a5461e7c"
APP_NAME = "HHJCDesk"


def disable_step(text: str, name: str) -> str:
    marker = f"      - name: {name}\n"
    i = text.find(marker)
    if i < 0:
        raise SystemExit(f"step not found: {name}")
    j = text.find("\n      - name: ", i + len(marker))
    if j < 0:
        j = len(text)
    block = text[i:j]
    new_block, n = re.subn(
        r"(?m)^        if: .*$", "        if: ${{ false }}", block, count=1
    )
    if n != 1:
        raise SystemExit(f"step has no condition to disable: {name}")
    return text[:i] + new_block + text[j:]


def main() -> int:
    parser = argparse.ArgumentParser()
    parser.add_argument("--custom-txt-sha256", required=True)
    args = parser.parse_args()
    sha = args.custom_txt_sha256.strip().lower()
    if not re.fullmatch(r"[0-9a-f]{64}", sha):
        raise SystemExit(f"not a sha256: {args.custom_txt_sha256}")

    lines = SOURCE.read_text(encoding="utf-8").splitlines(keepends=True)
    i_env = next(i for i, line in enumerate(lines) if line.rstrip() == "env:")
    i_jobs = next(i for i, line in enumerate(lines) if line.rstrip() == "jobs:")
    env_lines = lines[i_env + 1 : i_jobs]

    i_win = next(
        i for i, line in enumerate(lines) if line.startswith("  build-for-windows-flutter:")
    )
    i_end = next(
        i for i, line in enumerate(lines) if line.startswith("  build-for-windows-sciter:")
    )
    win_text = "".join(lines[i_win:i_end])

    env_text = "".join(
        line
        for line in env_lines
        if "TAG_NAME:" not in line
        and "ANDROID_SIGNING_KEY:" not in line
        and "MACOS_P12_BASE64:" not in line
    )
    env_text = env_text.replace(
        'UPLOAD_ARTIFACT: "${{ inputs.upload-artifact }}"', 'UPLOAD_ARTIFACT: "true"'
    )
    env_text = env_text.replace(
        'PUBLISH_UPDATE_METADATA: "${{ inputs.publish-update-metadata }}"',
        'PUBLISH_UPDATE_METADATA: "false"',
    )
    env_text = env_text.replace(
        'SIGN_BASE_URL: "${{ secrets.SIGN_BASE_URL }}"', 'SIGN_BASE_URL: "-2"'
    )

    # inputs.upload-artifact -> constants. The negated guards become `true`
    # (cache on, rust tests on); the plain one (download topmost) is fixed below.
    win_text = win_text.replace("!inputs.upload-artifact", "true")
    win_text = win_text.replace("inputs.upload-artifact", "false")

    # The topmost-injection helper must still be downloaded.
    win_text = win_text.replace(
        f"      - name: Download RustDeskTempTopMostWindow artifacts\n"
        f"        uses: {DOWNLOAD_ARTIFACT} # v8.0.1\n"
        f"        if: ${{{{ false }}}}",
        f"      - name: Download RustDeskTempTopMostWindow artifacts\n"
        f"        uses: {DOWNLOAD_ARTIFACT} # v8.0.1\n"
        f"        if: ${{{{ true }}}}",
    )
    if "if: ${{ true }}" not in win_text:
        raise SystemExit("failed to restore the topmost artifact download condition")

    # Keep only the x64 matrix entry.
    win_text = re.sub(
        r"          - \{\n              target: aarch64-pc-windows-msvc,.*?\n            \}\n",
        "",
        win_text,
        flags=re.S,
    )

    # The prebuilt printer adapter DLL verifies custom.txt with its own baked-in
    # upstream key and exits the process (code 3) when that fails, so align it
    # with the fork's key before the msi is packaged.
    patch_adapter = """      - name: Align printer driver adapter custom client key
        shell: pwsh
        run: |
          python deploy/company/m2/tools/patch_printer_adapter.py --dll ./rustdesk/printer_driver_adapter.dll

"""

    inject = f"""      - name: Inject signed custom client config
        shell: pwsh
        run: |
          $url = "https://desk.zoomer.top/downloads/custom-client.txt"
          $expected = "{sha}"
          Invoke-WebRequest -Uri $url -OutFile custom-client.txt
          $actual = (Get-FileHash custom-client.txt -Algorithm SHA256).Hash.ToLower()
          if ($actual -ne $expected) {{ throw "custom-client.txt: SHA-256 mismatch ($actual)" }}
          Copy-Item custom-client.txt ./rustdesk/custom.txt
          Rename-Item -Path ./rustdesk/rustdesk.exe -NewName {APP_NAME}.exe
          Write-Host "Injected custom.txt ($actual)"

"""
    marker = "      - name: Run the Rust tests\n"
    if marker not in win_text:
        raise SystemExit("marker not found: Run the Rust tests")
    win_text = win_text.replace(marker, patch_adapter + inject + marker, 1)

    # The MSI must be built under the branded app name: registry keys, service
    # name, install dir and exe name all derive from it at build time. The
    # self-extracted-exe step that used to create ./SignOutput is disabled, so
    # create it here before the msi is moved into it.
    msi_cmd = (
        "          pushd ./res/msi\n"
        "          python preprocess.py --arp -d ../../rustdesk\n"
    )
    if msi_cmd not in win_text:
        raise SystemExit("marker not found: Build msi preprocess command")
    win_text = win_text.replace(
        msi_cmd,
        "          New-Item -ItemType Directory -Force -Path ./SignOutput | Out-Null\n"
        "          pushd ./res/msi\n"
        f"          python preprocess.py --arp -d ../../rustdesk --app-name {APP_NAME}\n",
        1,
    )

    # Update-template and self-extracted-exe paths assume an exe named
    # rustdesk.exe; M2 delivers the branded MSI only.
    for step in (
        "Build pre-built MSI template",
        "Upload unsigned msi template",
        "Build self-extracted executable",
    ):
        win_text = disable_step(win_text, step)

    upload = f"""      - name: Upload HHJC Desk MSI
        uses: {UPLOAD_ARTIFACT} # v7.0.1
        with:
          name: hhjc-desk-windows-x64-msi
          path: ./SignOutput/rustdesk-${{{{ env.VERSION }}}}-${{{{ matrix.job.arch }}}}.msi
          if-no-files-found: error

"""
    marker = "      - name: Publish Release\n"
    if marker not in win_text:
        raise SystemExit("marker not found: Publish Release")
    win_text = win_text.replace(marker, upload + marker, 1)

    # The release step needs a pushed tag; the fork only produces artifacts.
    publish_cond = (
        "        if: env.UPLOAD_ARTIFACT == 'true' && env.PUBLISH_UPDATE_METADATA != 'true'\n"
    )
    if publish_cond not in win_text:
        raise SystemExit("Publish Release condition not found")
    win_text = win_text.replace(publish_cond, "        if: ${{ false }}\n", 1)

    header = """name: Company M2 Windows Build

on:
  push:
    branches:
      - company/m2-client
  workflow_dispatch:

env:
"""
    jobs_head = """jobs:
  generate-bridge:
    uses: ./.github/workflows/bridge.yml

  build-RustDeskTempTopMostWindow:
    uses: ./.github/workflows/third-party-RustDeskTempTopMostWindow.yml
    with:
      upload-artifact: true
      target: windows-2022
      configuration: Release
      platform: x64
      target_version: Windows10

"""
    TARGET.write_text(header + env_text + jobs_head + win_text, encoding="utf-8", newline="\n")
    print(f"wrote {TARGET}")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
