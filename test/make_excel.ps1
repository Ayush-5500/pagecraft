# Every value goes in as text through Formula: PowerShell remembers the first type it sent and refuses others.
# Makes real Excel test files (new and old kind) with the Office on this PC: .\make_excel.ps1 <outDir>
param([Parameter(Mandatory)][string]$Out)
$ErrorActionPreference = 'Stop'
New-Item -ItemType Directory -Force $Out | Out-Null
$Out = (Resolve-Path $Out).Path
$xl = New-Object -ComObject Excel.Application
$xl.DisplayAlerts = $false
try {
    $b = $xl.Workbooks.Add()
    $s = $b.Worksheets.Item(1)
    $s.Name = "Bill"
    $s.Range("A1:E1").Merge(); $s.Range("A1").Formula = "Monthly bill"; $s.Range("A1").HorizontalAlignment = -4108
    $s.Range("A1").Font.Bold = $true; $s.Range("A1").Font.Size = 16; $s.Range("A1").Interior.Color = 65535
    $k = 1; foreach ($h in "Item", "Date", "Price", "Share", "OK") { $s.Cells.Item(3, $k).Formula = "$h"; $s.Cells.Item(3, $k).Font.Bold = $true; $k++ }
    foreach ($r in 4..60) {
        $s.Cells.Item($r, 1).Formula = "Item number $r"
        $s.Cells.Item($r, 2).Formula = "$(45291 + $r)"; $s.Cells.Item($r, 2).NumberFormat = "dd/mm/yyyy"
        $s.Cells.Item($r, 3).Formula = "$(1234567 + $r).5"; $s.Cells.Item($r, 3).NumberFormat = "#,##0.00"
        $s.Cells.Item($r, 4).Formula = "0.125"; $s.Cells.Item($r, 4).NumberFormat = "0.0%"
        $s.Cells.Item($r, 5).Formula = "TRUE"
    }
    $s.Range("A3:E60").Borders.LineStyle = 1
    $s.Range("C61").Formula = "=SUM(C4:C60)"; $s.Range("A61").Formula = '="To"&"tal"'
    $s.Range("A63").Formula = "A long note that runs on over the empty cells beside it, caf$([char]0xE9) $([char]0x20B9)500"
    $s.Columns.Item(1).ColumnWidth = 18; $s.Columns.Item(2).ColumnWidth = 12; $s.Columns.Item(3).ColumnWidth = 14
    $w = $b.Worksheets.Add([Type]::Missing, $s)
    $w.Name = "Wide"
    foreach ($c in 1..44) { $w.Cells.Item(1, $c).Formula = "Column $c"; $w.Cells.Item(2, $c).Formula = "$($c * 1000)" }
    $b.SaveAs("$Out\book.xlsx", 51)
    $b.SaveAs("$Out\book.xls", 56)
    $b.Close($false)
} finally { $xl.Quit() }
