package com.rainw.mizu.desktop.ui

import androidx.compose.ui.awt.ComposeWindow
import com.sun.jna.Pointer
import com.sun.jna.WString
import com.sun.jna.platform.win32.COM.COMInvoker
import com.sun.jna.platform.win32.Guid
import com.sun.jna.platform.win32.Ole32
import com.sun.jna.ptr.IntByReference
import com.sun.jna.ptr.PointerByReference

/** Windows 11 原生「选择文件夹」对话框（IFileOpenDialog + FOS_PICKFOLDERS） */
object FolderPicker {

    private const val CLSID_FILE_OPEN_DIALOG = "dc1c5a9c-e88a-4dde-a5a1-60f82a20aef7"
    private const val IID_IFILE_OPEN_DIALOG = "d57c7288-d4ad-4768-be02-9d969532d960"
    private const val CLSID_FILE_SAVE_DIALOG = "c0b4e2f3-ba21-4773-8dba-335ec946eb8b"
    private const val IID_IFILE_SAVE_DIALOG = "84bccd23-5fde-4cdb-aea4-af64b83d78ab"
    private const val CLSCTX_INPROC_SERVER = 0x1
    private const val COINIT_APARTMENTTHREADED = 0x2
    private const val COINIT_DISABLE_OLE1DDE = 0x4
    private const val FOS_OVERWRITEPROMPT = 0x2
    private const val FOS_NOCHANGEDIR = 0x8
    private const val FOS_PICKFOLDERS = 0x20
    private const val FOS_FORCEFILESYSTEM = 0x40
    private const val FOS_PATHMUSTEXIST = 0x800
    private const val FOS_FILEMUSTEXIST = 0x1000
    private const val SIGDN_FILESYSPATH = 0x80058000.toInt()
    private const val ERROR_CANCELLED = 0x800704C7.toInt()
    private const val RPC_E_CHANGED_MODE = 0x80010106.toInt()

    /** IFileDialog 虚表方法序号 */
    private const val VT_SHOW = 3
    private const val VT_SET_OPTIONS = 9
    private const val VT_GET_OPTIONS = 10
    private const val VT_SET_FILE_NAME = 15
    private const val VT_SET_TITLE = 17
    private const val VT_SET_OK_BUTTON_LABEL = 18
    private const val VT_GET_RESULT = 20
    private const val VT_SET_DEFAULT_EXTENSION = 22

    /** IShellItem 虚表方法序号 */
    private const val VT_GET_DISPLAY_NAME = 5

    fun chooseFolder(window: ComposeWindow, title: String = "选择音乐文件夹"): String? {
        if (!System.getProperty("os.name", "").startsWith("Windows")) return null
        val ownerHandle = runCatching { window.windowHandle }.getOrDefault(0L)
        var selected: String? = null
        // 在独立 STA 线程弹出原生对话框，避免与 AWT 线程的 COM 套间模式冲突
        val thread = Thread({ selected = showDialog(ownerHandle, title) }, "Mizu-FolderPicker")
        thread.isDaemon = true
        thread.start()
        thread.join()
        return selected
    }

    /** Windows 11 原生「打开文件」对话框（支持默认文件名，例如按歌曲名预填） */
    fun pickFile(window: ComposeWindow, title: String = "选择文件", defaultName: String? = null): String? {
        if (!System.getProperty("os.name", "").startsWith("Windows")) return null
        val ownerHandle = runCatching { window.windowHandle }.getOrDefault(0L)
        var selected: String? = null
        val thread = Thread(
            { selected = showFileDialog(ownerHandle, title, save = false, defaultName = defaultName, defaultExt = null) },
            "Mizu-FilePicker"
        )
        thread.isDaemon = true
        thread.start()
        thread.join()
        return selected
    }

    /** Windows 11 原生「另存为」对话框（资源管理器样式，不再是旧版 AWT 对话框） */
    fun saveFile(
        window: ComposeWindow,
        title: String = "保存文件",
        defaultName: String = "",
        defaultExt: String? = null
    ): String? {
        if (!System.getProperty("os.name", "").startsWith("Windows")) return null
        val ownerHandle = runCatching { window.windowHandle }.getOrDefault(0L)
        var selected: String? = null
        val thread = Thread(
            {
                selected = showFileDialog(
                    ownerHandle,
                    title,
                    save = true,
                    defaultName = defaultName.takeIf { it.isNotBlank() },
                    defaultExt = defaultExt
                )
            },
            "Mizu-FileSaver"
        )
        thread.isDaemon = true
        thread.start()
        thread.join()
        return selected
    }

    private fun showFileDialog(
        ownerHandle: Long,
        title: String,
        save: Boolean,
        defaultName: String?,
        defaultExt: String?
    ): String? {
        val hrInit = Ole32.INSTANCE.CoInitializeEx(
            null,
            COINIT_APARTMENTTHREADED or COINIT_DISABLE_OLE1DDE
        ).toInt()
        val shouldUninitialize = hrInit >= 0
        if (hrInit < 0 && hrInit != RPC_E_CHANGED_MODE) return null
        try {
            val dialogRef = PointerByReference()
            val hrCreate = Ole32.INSTANCE.CoCreateInstance(
                Guid.GUID(if (save) CLSID_FILE_SAVE_DIALOG else CLSID_FILE_OPEN_DIALOG),
                null,
                CLSCTX_INPROC_SERVER,
                Guid.GUID(if (save) IID_IFILE_SAVE_DIALOG else IID_IFILE_OPEN_DIALOG),
                dialogRef
            ).toInt()
            if (hrCreate < 0) return null
            val dialog = ComPtr(dialogRef.value ?: return null)
            try {
                val options = IntByReference(0)
                if (dialog.callInt(VT_GET_OPTIONS, options) < 0) return null
                val newOptions = if (save) {
                    options.value or FOS_OVERWRITEPROMPT or FOS_FORCEFILESYSTEM or FOS_PATHMUSTEXIST or FOS_NOCHANGEDIR
                } else {
                    options.value or FOS_FORCEFILESYSTEM or FOS_PATHMUSTEXIST or FOS_FILEMUSTEXIST or FOS_NOCHANGEDIR
                }
                if (dialog.callInt(VT_SET_OPTIONS, newOptions) < 0) return null
                dialog.callInt(VT_SET_TITLE, WString(title))
                if (!defaultName.isNullOrBlank()) {
                    dialog.callInt(VT_SET_FILE_NAME, WString(defaultName))
                }
                if (!defaultExt.isNullOrBlank()) {
                    dialog.callInt(VT_SET_DEFAULT_EXTENSION, WString(defaultExt))
                }
                dialog.callInt(VT_SET_OK_BUTTON_LABEL, WString(if (save) "保存" else "打开"))
                val owner = if (ownerHandle != 0L) Pointer(ownerHandle) else null
                val hrShow = dialog.callInt(VT_SHOW, owner)
                if (hrShow == ERROR_CANCELLED || hrShow < 0) return null
                val itemRef = PointerByReference()
                if (dialog.callInt(VT_GET_RESULT, itemRef) < 0) return null
                val item = ComPtr(itemRef.value ?: return null)
                try {
                    val nameRef = PointerByReference()
                    if (item.callInt(VT_GET_DISPLAY_NAME, SIGDN_FILESYSPATH, nameRef) < 0) return null
                    val name = nameRef.value ?: return null
                    return try {
                        name.getWideString(0)
                    } finally {
                        Ole32.INSTANCE.CoTaskMemFree(name)
                    }
                } finally {
                    item.release()
                }
            } finally {
                dialog.release()
            }
        } finally {
            if (shouldUninitialize) Ole32.INSTANCE.CoUninitialize()
        }
    }

    private fun showDialog(ownerHandle: Long, title: String): String? {
        val hrInit = Ole32.INSTANCE.CoInitializeEx(
            null,
            COINIT_APARTMENTTHREADED or COINIT_DISABLE_OLE1DDE
        ).toInt()
        val shouldUninitialize = hrInit >= 0
        if (hrInit < 0 && hrInit != RPC_E_CHANGED_MODE) return null
        try {
            val dialogRef = PointerByReference()
            val hrCreate = Ole32.INSTANCE.CoCreateInstance(
                Guid.GUID(CLSID_FILE_OPEN_DIALOG),
                null,
                CLSCTX_INPROC_SERVER,
                Guid.GUID(IID_IFILE_OPEN_DIALOG),
                dialogRef
            ).toInt()
            if (hrCreate < 0) return null
            val dialog = ComPtr(dialogRef.value ?: return null)
            try {
                val options = IntByReference(0)
                if (dialog.callInt(VT_GET_OPTIONS, options) < 0) return null
                val newOptions = options.value or
                    FOS_PICKFOLDERS or
                    FOS_FORCEFILESYSTEM or
                    FOS_PATHMUSTEXIST or
                    FOS_NOCHANGEDIR
                if (dialog.callInt(VT_SET_OPTIONS, newOptions) < 0) return null
                dialog.callInt(VT_SET_TITLE, WString(title))
                dialog.callInt(VT_SET_OK_BUTTON_LABEL, WString("选择文件夹"))
                val owner = if (ownerHandle != 0L) Pointer(ownerHandle) else null
                val hrShow = dialog.callInt(VT_SHOW, owner)
                if (hrShow == ERROR_CANCELLED || hrShow < 0) return null
                val itemRef = PointerByReference()
                if (dialog.callInt(VT_GET_RESULT, itemRef) < 0) return null
                val item = ComPtr(itemRef.value ?: return null)
                try {
                    val nameRef = PointerByReference()
                    if (item.callInt(VT_GET_DISPLAY_NAME, SIGDN_FILESYSPATH, nameRef) < 0) {
                        return null
                    }
                    val name = nameRef.value ?: return null
                    return try {
                        name.getWideString(0)
                    } finally {
                        Ole32.INSTANCE.CoTaskMemFree(name)
                    }
                } finally {
                    item.release()
                }
            } finally {
                dialog.release()
            }
        } finally {
            if (shouldUninitialize) Ole32.INSTANCE.CoUninitialize()
        }
    }

    /** 调用 COM 对象虚表方法的最小封装 */
    private class ComPtr(ptr: Pointer) : COMInvoker() {
        init {
            pointer = ptr
        }

        fun callInt(index: Int, vararg args: Any?): Int {
            @Suppress("UNCHECKED_CAST")
            return _invokeNativeInt(index, args as Array<Any?>)
        }

        fun release() {
            callInt(2)
        }
    }
}
