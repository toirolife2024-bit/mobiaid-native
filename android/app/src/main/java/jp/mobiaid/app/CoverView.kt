package jp.mobiaid.app

import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.View
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView

/** 画面全体を覆う案内（ロック中・通信できないとき）。文字とボタンは大きめにし、1つの操作だけを出す */
object CoverView {
    fun build(context: Context, title: String, text: String, action: String, onClick: () -> Unit): View {
        val dp = context.resources.displayMetrics.density
        fun px(v: Int) = (v * dp).toInt()
        return LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setPadding(px(24), px(24), px(24), px(24))
            setBackgroundColor(Color.WHITE)
            isClickable = true   // 下の画面に触れないようにする
            addView(TextView(context).apply {
                this.text = title
                textSize = 21f
                typeface = Typeface.DEFAULT_BOLD
                setTextColor(Color.parseColor("#17324D"))
                gravity = Gravity.CENTER
            })
            addView(TextView(context).apply {
                this.text = text
                textSize = 17f
                setTextColor(Color.parseColor("#475467"))
                setLineSpacing(0f, 1.2f)
                gravity = Gravity.CENTER
                setPadding(0, px(14), 0, px(24))
            })
            addView(Button(context).apply {
                this.text = action
                textSize = 18f
                typeface = Typeface.DEFAULT_BOLD
                setTextColor(Color.WHITE)
                background = GradientDrawable().apply { cornerRadius = px(12).toFloat(); setColor(AppProfile.COLOR) }
                stateListAnimator = null
                minHeight = px(56)
                setOnClickListener { onClick() }
            }, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT))
        }
    }
}
