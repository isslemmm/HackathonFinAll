param(
    [string]$SchemaFile = (Join-Path $PSScriptRoot '../../mizan_schema.sql'),
    [string]$DemoSchema = 'mizan_m4_demo_01'
)

$ErrorActionPreference = 'Stop'
$repositoryRoot = Split-Path -Parent $PSScriptRoot
$schemaPath = (Resolve-Path -LiteralPath $SchemaFile -ErrorAction Stop).Path

if ($DemoSchema -notmatch '^mizan_m4_demo_[A-Za-z0-9_]+$') {
    throw 'DemoSchema must match mizan_m4_demo_<suffix>. The development database name is not accepted.'
}
if ([string]::IsNullOrWhiteSpace($env:DB_USER)) { $env:DB_USER = 'root' }
if ($null -eq $env:DB_PASSWORD) { $env:DB_PASSWORD = '' }

$adminUrl = 'jdbc:mariadb://127.0.0.1:3306/'
$demoUrl = "jdbc:mariadb://127.0.0.1:3306/$DemoSchema"
$oldDbUrl = $env:DB_URL
$env:DB_URL = $demoUrl

Push-Location $repositoryRoot
try {
    Write-Host "Preparing isolated schema $DemoSchema from $schemaPath"
    & .\mvnw.cmd "-Dmizan.demo.schema=$DemoSchema" "-Dmizan.demo.admin.url=$adminUrl" `
        "-Dmizan.demo.ddl=$schemaPath" -Dtest=M4DemoSchemaProvisionIT test
    if ($LASTEXITCODE -ne 0) { throw "Reference-schema preparation failed with exit code $LASTEXITCODE." }

    Write-Host "Loading and verifying the fictitious M4 dataset in $DemoSchema"
    & .\mvnw.cmd "-Dmizan.demo.url=$demoUrl" -Dtest=M4DemoDataSeedIT test
    if ($LASTEXITCODE -ne 0) { throw "M4 demo seed/verification failed with exit code $LASTEXITCODE." }

    Write-Host ''
    Write-Host 'Generated demonstration account identifiers:'
    Get-Content -Encoding UTF8 -LiteralPath 'target/m4-demo-identifiers.txt'
    Write-Host ''
    Write-Host "Seed complete. No password is emitted. Isolated database: $DemoSchema"
}
finally {
    Pop-Location
    if ($null -eq $oldDbUrl) { Remove-Item Env:DB_URL -ErrorAction SilentlyContinue }
    else { $env:DB_URL = $oldDbUrl }
}
