package com.github.tvbox.osc.ui.dialog;

import android.content.Context;
import android.view.View;
import android.widget.TextView;

import androidx.annotation.StringRes;

import com.github.tvbox.osc.R;

public final class DownloadConfirmDialog extends BaseDialog {
    private final TextView cancel;

    public DownloadConfirmDialog(Context context, @StringRes int title, CharSequence message,
                                 @StringRes int confirmLabel, Runnable confirm) {
        super(context, R.style.CustomDialogStyleDim);
        setContentView(R.layout.dialog_confirm);
        TextView heading = findViewById(R.id.confirmation);
        heading.setText(title);
        TextView detail = findViewById(R.id.confirmMessage);
        detail.setText(message);
        detail.setVisibility(View.VISIBLE);
        setAction(findViewById(R.id.btnConfirm), confirmLabel, confirm);
        cancel = findViewById(R.id.btnCancel);
        cancel.setText(android.R.string.cancel);
        cancel.setFocusableInTouchMode(true);
        cancel.setOnClickListener(view -> dismiss());
    }

    public void setAlternative(@StringRes int label, Runnable action) {
        TextView alternative = findViewById(R.id.btnAlternative);
        setAction(alternative, label, action);
        alternative.setVisibility(View.VISIBLE);
    }

    private void setAction(TextView button, @StringRes int label, Runnable action) {
        button.setText(label);
        button.setOnClickListener(view -> {
            dismiss();
            action.run();
        });
    }

    @Override public void show() {
        super.show();
        if (isShowing()) cancel.requestFocus();
    }
}
