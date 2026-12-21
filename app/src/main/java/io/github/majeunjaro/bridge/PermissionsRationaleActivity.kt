package io.github.majeunjaro.bridge

import android.os.Bundle
import android.widget.LinearLayout
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity

class PermissionsRationaleActivity : AppCompatActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val layout = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(64, 96, 64, 64)
        }
        val title = TextView(this).apply {
            text = "마즌자로 헬스 커넥트 권한 안내"
            textSize = 20f
        }
        val body = TextView(this).apply {
            text = "\n마즌자로 헬스 브릿지는 사용자가 직접 허용한 경우에만 운동 세션, 소모 칼로리, 걸음 수, 체중 데이터를 읽어 마즌자로 계정과 동기화합니다.\n\n수집된 데이터는 광고·마케팅 등 다른 목적으로 사용하지 않습니다."
            textSize = 15f
        }
        layout.addView(title)
        layout.addView(body)
        setContentView(layout)
    }
}
