#!/usr/bin/env bash
set -euo pipefail

ufw default deny incoming
ufw default allow outgoing
ufw allow 22/tcp comment 'ssh'
ufw allow 80/tcp comment 'acme http-01 and 301 to 443'
ufw allow 443/tcp comment 'https api'
ufw allow 21115/tcp comment 'rustdesk nat test'
ufw allow 21116/tcp comment 'rustdesk id tcp'
ufw allow 21116/udp comment 'rustdesk id udp'
ufw allow 21117/tcp comment 'rustdesk relay'
ufw --force enable
ufw status numbered
