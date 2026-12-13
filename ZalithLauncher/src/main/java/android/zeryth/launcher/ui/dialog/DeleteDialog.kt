package android.zeryth.launcher.ui.dialog

import android.annotation.SuppressLint
import android.content.Context
import android.zeryth.launcher.R
import android.zeryth.launcher.task.Task
import android.zeryth.launcher.task.TaskExecutors
import org.apache.commons.io.FileUtils
import java.io.File

@SuppressLint("CheckResult")
class DeleteDialog(private val context: Context, endTask: Task<*>, files: List<File>) {
    private val mDialog: TipDialog = TipDialog.Builder(context).apply {
        setCancelable(false)

        val singleFile = files.size == 1
        val file = files[0]
        val isFolder = file.isDirectory

        setTitle(
            if (singleFile) (
                    if (isFolder) R.string.file_delete_dir
                    else R.string.file_tips
            ) else R.string.file_delete_multiple_items_title
        )

        setMessage(
            if (singleFile) (
                    if (isFolder) R.string.file_delete_dir_message
                    else R.string.file_delete
            ) else R.string.file_delete_multiple_items_message
        )

        setConfirm(R.string.generic_delete)
        setWarning()

        setConfirmClickListener {
            // Inline replacement for ZL1's FileDeletionHandler: delete on IO, then run the callback task.
            TaskExecutors.getIO().execute {
                files.forEach { f ->
                    try {
                        if (f.isDirectory) FileUtils.deleteDirectory(f) else f.delete()
                    } catch (e: Exception) {
                    }
                }
                endTask?.execute()
            }
        }
    }.buildDialog()

    fun show() {
        mDialog.show()
    }
}
