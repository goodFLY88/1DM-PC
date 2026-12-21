Option Explicit
Dim shell, fso, base
Set shell = CreateObject("WScript.Shell")
Set fso = CreateObject("Scripting.FileSystemObject")
base = fso.GetParentFolderName(WScript.ScriptFullName)
shell.CurrentDirectory = base
On Error Resume Next
shell.Run "pythonw.exe """ & base & "\main.py""", 0, False
If Err.Number <> 0 Then
    Err.Clear
    shell.Run "pyw.exe -3 """ & base & "\main.py""", 0, False
    If Err.Number <> 0 Then
        Err.Clear
        shell.Run "python.exe """ & base & "\main.py""", 0, False
    End If
End If
