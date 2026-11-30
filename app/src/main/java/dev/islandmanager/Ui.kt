package dev.islandmanager

import android.app.AlertDialog
import android.content.Context
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.text.InputType
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.Switch
import android.widget.TextView

/** Small helpers for building the settings screens in code (no XML, no AndroidX). */
object Ui {

    fun Context.dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    fun Context.text(s: CharSequence, sizeSp: Float = 15f, bold: Boolean = false, dim: Boolean = false) =
        TextView(this).apply {
            text = s
            setTextSize(TypedValue.COMPLEX_UNIT_SP, sizeSp)
            if (bold) typeface = Typeface.DEFAULT_BOLD
            if (dim) alpha = 0.65f
        }

    fun Context.section(title: String) = text(title.uppercase(), 13f, bold = true, dim = true)
        .apply { setPadding(0, dp(24), 0, dp(6)) }

    fun Context.hint(s: String) = text(s, 13f, dim = true).apply { setPadding(0, 0, 0, dp(6)) }

    fun Context.vertical(padH: Int = 20) = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(dp(padH), dp(8), dp(padH), dp(32))
    }

    /** A switch with a label and an optional hint underneath. */
    fun Context.switchRow(label: String, hint: String? = null, checked: Boolean, onChange: (Boolean) -> Unit): View =
        LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, dp(8), 0, dp(8))
            addView(Switch(context).apply {
                text = label
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f)
                isChecked = checked
                setOnCheckedChangeListener { _, on -> onChange(on) }
            })
            hint?.let { addView(hint(it)) }
        }

    /**
     * A row showing "Label: current value"; tapping opens a single-choice dialog.
     */
    fun Context.choiceRow(label: String, options: List<String>, current: Int, hint: String? = null, onPick: (Int) -> Unit): View {
        val value = text(options.getOrElse(current) { "" }, 15f).apply { alpha = 0.8f }
        return LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, dp(10), 0, dp(10))
            isClickable = true
            setBackgroundResource(android.R.drawable.list_selector_background)
            addView(text(label, 16f))
            addView(value)
            hint?.let { addView(hint(it)) }
            var selected = current
            setOnClickListener {
                AlertDialog.Builder(context)
                    .setTitle(label)
                    .setSingleChoiceItems(options.toTypedArray(), selected) { d, which ->
                        selected = which
                        value.text = options[which]
                        onPick(which)
                        d.dismiss()
                    }
                    .setNegativeButton(android.R.string.cancel, null)
                    .show()
            }
        }
    }

    fun Context.button(label: String, onClick: () -> Unit) = Button(this).apply {
        text = label
        isAllCaps = false
        setOnClickListener { onClick() }
    }

    /** Text field with a Save button. */
    fun Context.inputRow(label: String, value: String, hintText: String, numeric: Boolean = false, onSave: (String) -> Unit): View =
        LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, dp(8), 0, dp(8))
            addView(text(label, 16f))
            val row = LinearLayout(context).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
            val edit = EditText(context).apply {
                setText(value)
                hint = hintText
                isSingleLine = true
                if (numeric) inputType = InputType.TYPE_CLASS_NUMBER
            }
            row.addView(edit, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            row.addView(button("Save") { onSave(edit.text.toString()); edit.clearFocus() })
            addView(row)
        }

    /** Rounded tinted background used for highlighted tabs and status chips. */
    fun Context.pill(color: Int) = GradientDrawable().apply {
        cornerRadius = dp(18).toFloat()
        setColor(color)
    }
}
