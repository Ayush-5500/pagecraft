# Makes real Word/PowerPoint 97-2003 test files with the Office on this PC: powershell -File make_old.ps1 <outDir>
param([Parameter(Mandatory)][string]$Out)
$ErrorActionPreference = 'Stop'
New-Item -ItemType Directory -Force $Out | Out-Null
$Out = (Resolve-Path $Out).Path

Add-Type -AssemblyName System.Drawing
$png = "$Out\photo.png"
$bmp = New-Object System.Drawing.Bitmap 320, 200
$g = [System.Drawing.Graphics]::FromImage($bmp)
$g.Clear([System.Drawing.Color]::SteelBlue); $g.FillEllipse([System.Drawing.Brushes]::Orange, 60, 30, 200, 140); $g.Dispose()
$bmp.Save($png, [System.Drawing.Imaging.ImageFormat]::Png); $bmp.Dispose()

$word = New-Object -ComObject Word.Application
$word.DisplayAlerts = 0
try {
    $d = $word.Documents.Add()
    $s = $word.Selection
    $s.Style = "Title"; $s.TypeText("Old Word Test"); $s.TypeParagraph()
    $s.Style = "Heading 1"; $s.TypeText("First heading"); $s.TypeParagraph()
    $s.Style = "Normal"
    $s.TypeText("Plain text, then "); $s.Font.Bold = 1; $s.TypeText("bold"); $s.Font.Bold = 0; $s.TypeText(", ")
    $s.Font.Italic = 1; $s.TypeText("italic"); $s.Font.Italic = 0; $s.TypeText(", ")
    $s.Font.Color = 255; $s.Font.Size = 18; $s.TypeText("big red"); $s.Font.Reset(); $s.TypeText(". Accents: caf$([char]0xE9), $([char]0x20B9)500, $([char]0x0928)$([char]0x092E)."); $s.TypeParagraph()
    $s.ParagraphFormat.Alignment = 1; $s.TypeText("Centred line"); $s.TypeParagraph(); $s.ParagraphFormat.Alignment = 0
    $s.Range.ListFormat.ApplyBulletDefault(); $s.TypeText("Bullet one"); $s.TypeParagraph(); $s.TypeText("Bullet two"); $s.TypeParagraph()
    $s.Range.ListFormat.RemoveNumbers()
    $s.Range.ListFormat.ApplyNumberDefault(); $s.TypeText("Number one"); $s.TypeParagraph(); $s.TypeText("Number two"); $s.TypeParagraph()
    $s.Range.ListFormat.RemoveNumbers()
    $t = $d.Tables.Add($s.Range, 3, 3)
    $t.Borders.Enable = 1
    foreach ($r in 1..3) { foreach ($c in 1..3) { $t.Cell($r, $c).Range.Text = "r$r c$c" } }
    $t.Cell(1, 1).Merge($t.Cell(1, 2)); $t.Cell(1, 1).Shading.BackgroundPatternColor = 65535
    $s.EndKey(6) | Out-Null
    $s.TypeText("Picture in line:"); $s.TypeParagraph()
    $s.InlineShapes.AddPicture($png) | Out-Null
    $s.EndKey(6) | Out-Null
    $s.TypeParagraph()
    $box = $d.Shapes.AddTextbox(1, 300, 120, 180, 60)
    $box.TextFrame.TextRange.Text = "Words in a text box"
    $float = $d.Shapes.AddPicture($png, $false, $true, 320, 420, 160, 100)
    $s.InsertBreak(7)
    $s.TypeText("Second page.")
    $d.PageSetup.LeftMargin = 54; $d.PageSetup.RightMargin = 54
    $h = $d.Sections.Item(1).Headers.Item(1).Range; $h.Text = "Running header"
    $f = $d.Sections.Item(1).Footers.Item(1).Range; $f.Text = "Page "; $f.Collapse(0); $d.Fields.Add($f, 33) | Out-Null
    $d.SaveAs2("$Out\old.doc", 0)
    $d.ExportAsFixedFormat("$Out\old-by-word.pdf", 17)
    $d.SaveAs2("$Out\new.docx", 16)
    $d.Close(0)
} finally { $word.Quit() }

$ppt = New-Object -ComObject PowerPoint.Application
try {
    $p = $ppt.Presentations.Add(0)
    $a = $p.Slides.Add(1, 1)
    $a.Shapes.Item(1).TextFrame.TextRange.Text = "Old Slides Test"
    $a.Shapes.Item(2).TextFrame.TextRange.Text = "A subtitle"
    $b = $p.Slides.Add(2, 2)
    $b.Shapes.Item(1).TextFrame.TextRange.Text = "Points"
    $body = $b.Shapes.Item(2).TextFrame.TextRange
    $body.Text = "First point`rSecond point`rA deeper point"
    $body.Paragraphs(3).IndentLevel = 2
    $body.Paragraphs(1).Font.Bold = -1
    $body.Paragraphs(2).Font.Color.RGB = 255
    $c = $p.Slides.Add(3, 12)
    $c.Shapes.AddPicture($png, 0, -1, 60, 80, 320, 200) | Out-Null
    $r = $c.Shapes.AddShape(1, 420, 100, 200, 120); $r.Fill.ForeColor.RGB = 5287936; $r.TextFrame.TextRange.Text = "In a box"
    $o = $c.Shapes.AddShape(9, 420, 260, 160, 100); $o.Fill.ForeColor.RGB = 49407
    $tb = $c.Shapes.AddTextbox(1, 60, 320, 320, 60); $tb.TextFrame.TextRange.Text = "A free text box"; $tb.TextFrame.TextRange.Font.Size = 28
    $g1 = $c.Shapes.AddShape(5, 60, 420, 80, 60); $g2 = $c.Shapes.AddShape(7, 160, 420, 80, 60)
    $c.Shapes.Range([object[]]@($g1.Name, $g2.Name)).Group() | Out-Null
    $d = $p.Slides.Add(4, 11)
    $d.Shapes.Item(1).TextFrame.TextRange.Text = "A table"
    $tab = $d.Shapes.AddTable(2, 3, 80, 160, 560, 100).Table
    foreach ($row in 1..2) { foreach ($col in 1..3) { $tab.Cell($row, $col).Shape.TextFrame.TextRange.Text = "r$row c$col" } }
    $e = $p.Slides.Add(5, 2)
    $e.Shapes.Item(1).TextFrame.TextRange.Text = "Hidden one"; $e.SlideShowTransition.Hidden = -1
    $p.SaveAs("$Out\old.ppt", 1)
    $p.SaveAs("$Out\old-by-ppt.pdf", 32)
    $p.SaveAs("$Out\new.pptx", 24)
    $p.Close()
} finally { $ppt.Quit() }
Get-ChildItem $Out | Select-Object Name, Length
