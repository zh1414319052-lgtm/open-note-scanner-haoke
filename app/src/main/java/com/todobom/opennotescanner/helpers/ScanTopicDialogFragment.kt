package com.todobom.opennotescanner.helpers

import android.app.Dialog
import android.os.Bundle
import android.view.inputmethod.EditorInfo
import android.widget.EditText
import androidx.appcompat.app.AlertDialog
import androidx.fragment.app.DialogFragment
import com.todobom.opennotescanner.R

class ScanTopicDialogFragment : DialogFragment() {
    interface SetTopicDialogListener {
        fun onFinishTopicDialog(inputText: String?)
    }

    override fun onCreateDialog(savedInstanceState: Bundle?): Dialog {
        val hostActivity = requireActivity()
        val listener = hostActivity as SetTopicDialogListener

        val view = hostActivity.layoutInflater.inflate(R.layout.dialog_scan_topic, null)
        val scanTopic = view.findViewById<EditText>(R.id.editTextScanTopic)

        val dialog = AlertDialog.Builder(hostActivity)
            .setTitle(R.string.set_scan_topic)
            .setView(view)
            .setPositiveButton(R.string.set_scan_topic) { d, _ ->
                listener.onFinishTopicDialog(scanTopic.text?.toString())
                d.dismiss()
            }
            .setNegativeButton(R.string.skip_scan_topic) { d, _ ->
                listener.onFinishTopicDialog(null)
                d.dismiss()
            }
            .create()

        scanTopic.setOnEditorActionListener { _, actionId, _ ->
            if (actionId == EditorInfo.IME_ACTION_DONE) {
                listener.onFinishTopicDialog(scanTopic.text?.toString())
                dialog.dismiss()
                true
            } else {
                false
            }
        }
        return dialog
    }

    init {
        isCancelable = false
    }
}
