<#
.SYNOPSIS
  Formats the repository's PowerShell files with PSScriptAnalyzer.

.DESCRIPTION
  Applies PSScriptAnalyzerSettings.psd1 to every tracked or new PowerShell file. The analyzer
  version is pinned so local runs and CI format identically.

.PARAMETER Check
  Reports unformatted files and fails instead of rewriting them.

.PARAMETER InstallAnalyzer
  Installs the pinned PSScriptAnalyzer from the PowerShell Gallery for the current user if missing.

.EXAMPLE
  .\scripts\Format-PowerShell.ps1 -InstallAnalyzer

.EXAMPLE
  .\scripts\Format-PowerShell.ps1 -Check
#>
[CmdletBinding()]
param(
  [switch]$Check,
  [switch]$InstallAnalyzer
)

$ErrorActionPreference = 'Stop'

$analyzerVersion = '1.25.0'
$analyzer = @{ Name = 'PSScriptAnalyzer'; RequiredVersion = $analyzerVersion }
$available = Get-Module -ListAvailable PSScriptAnalyzer | Where-Object Version -EQ $analyzerVersion
if (-not $available) {
  if (-not $InstallAnalyzer) {
    throw "PSScriptAnalyzer $analyzerVersion not found. Re-run with -InstallAnalyzer to install it."
  }
  Install-Module @analyzer -Repository PSGallery -Scope CurrentUser -Force
}
Import-Module @analyzer

$repositoryRoot = Split-Path $PSScriptRoot -Parent
$settings = Join-Path $repositoryRoot 'PSScriptAnalyzerSettings.psd1'
$files = & git -C $repositoryRoot ls-files --cached --others --exclude-standard -- '*.ps1' '*.psm1' '*.psd1'
if ($LASTEXITCODE -ne 0) {
  throw 'git ls-files failed'
}

$unformatted = [System.Collections.Generic.List[string]]::new()
foreach ($file in $files) {
  $path = Join-Path $repositoryRoot $file
  $source = [System.IO.File]::ReadAllText($path)
  $formatted = Invoke-Formatter -ScriptDefinition $source -Settings $settings
  if ($formatted -ceq $source) {
    continue
  }
  $unformatted.Add($file)
  if (-not $Check) {
    [System.IO.File]::WriteAllText($path, $formatted)
    Write-Host "Formatted $file"
  }
}

if ($Check -and $unformatted.Count -gt 0) {
  throw "Not formatted (run scripts/Format-PowerShell.ps1): $($unformatted -join ', ')"
}
Write-Host "Checked $(@($files).Count) PowerShell files"
