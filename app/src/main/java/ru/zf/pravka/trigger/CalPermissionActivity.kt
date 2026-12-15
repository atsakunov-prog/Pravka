package ru.zf.pravka.trigger

import android.Manifest
import android.content.pm.PackageManager
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.result.contract.ActivityResultContracts
import ru.zf.pravka.PravkaApp
import ru.zf.pravka.ui.Feedback

/**
 * Прозрачное окно одного вопроса (как [MicPermissionActivity]): доступ к календарю телефона для помощника
 * (15.12.2026, `data/PhoneCalSync.kt`). Служба спросить не может — нужно окно. Дали — сразу кладём окно календаря в
 * Дела; не дали — тихо закрываемся, следующий вопрос — через три дня.
 */
class CalPermissionActivity : ComponentActivity() {

    private val requestPermission = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) {
            (application as PravkaApp).phoneCal.granted()
            Feedback.toast(this, "Календарь — помощнику: только чтение")
        }
        finish()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (checkSelfPermission(Manifest.permission.READ_CALENDAR) == PackageManager.PERMISSION_GRANTED) {
            (application as PravkaApp).phoneCal.granted()
            finish()
        } else {
            requestPermission.launch(Manifest.permission.READ_CALENDAR)
        }
    }
}
