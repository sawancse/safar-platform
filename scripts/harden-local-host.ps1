# Run in an ELEVATED PowerShell (Run as Administrator).
# Hardens a Windows machine that serves bhramankaro.com via Cloudflare Tunnel.
# Loopback traffic is not filtered by Windows Firewall, so cloudflared -> localhost keeps working.
#Requires -RunAsAdministrator
$ErrorActionPreference = 'Stop'

# 1. Native PostgreSQL: listen on loopback only (pg_hba already allows only 127.0.0.1/::1)
$conf = 'C:\Program Files\PostgreSQL\18\data\postgresql.conf'
Copy-Item $conf "$conf.bak-$(Get-Date -Format yyyyMMddHHmm)"
(Get-Content $conf) -replace "^\s*listen_addresses\s*=\s*'\*'.*", "listen_addresses = 'localhost'" | Set-Content $conf
Restart-Service postgresql-x64-18
Write-Host "Postgres now listening on localhost only"

# 2. Block inbound (non-loopback) to data stores and app services
$ports = '5432','6379','9092','9200','2181',
         '8080','8083','8084','8085','8086','8087','8088','8089','8090','8091','8092','8093','8094','8095','8096','8888',
         '3000','3001'
$name = 'Safar - block inbound (tunnel only)'
Get-NetFirewallRule -DisplayName $name -ErrorAction SilentlyContinue | Remove-NetFirewallRule
New-NetFirewallRule -DisplayName $name -Direction Inbound -Action Block -Protocol TCP `
    -LocalPort $ports -Profile Any | Out-Null
Write-Host "Firewall block rule added for $($ports -join ',')"

# 3. Report remaining wide listeners
Get-NetTCPConnection -State Listen | Where-Object { $_.LocalAddress -in '0.0.0.0','::' } |
  Sort-Object LocalPort | ForEach-Object {
    "{0}:{1} {2}" -f $_.LocalAddress,$_.LocalPort,(Get-Process -Id $_.OwningProcess -EA SilentlyContinue).ProcessName }
