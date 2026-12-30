Set WshShell = CreateObject("WScript.Shell")
BaseDir = CreateObject("Scripting.FileSystemObject").GetParentFolderName(WScript.ScriptFullName)
WshShell.Run """" & BaseDir & "\.venv\Scripts\pythonw.exe"" """ & BaseDir & "\app\tray.py""", 0, False
