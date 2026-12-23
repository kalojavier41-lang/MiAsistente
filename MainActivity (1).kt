package com.example.miasistente

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Bundle
import android.provider.ContactsContract.CommonDataKinds.Phone
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.speech.tts.TextToSpeech
import android.view.Gravity
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import java.text.Normalizer
import java.util.Locale

class MainActivity : Activity() {
    private lateinit var texto: TextView
    private lateinit var voz: TextToSpeech
    private var oido: SpeechRecognizer? = null
    private val datos by lazy { getSharedPreferences("asistente", MODE_PRIVATE) }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        texto = TextView(this).apply {
            textSize = 20f
            gravity = Gravity.CENTER
            text = "Toca el botón y habla"
        }
        val boton = Button(this).apply {
            text = "Hablar"
            setOnClickListener { escuchar() }
        }
        setContentView(LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setPadding(48, 48, 48, 48)
            addView(texto)
            addView(boton)
        })
        voz = TextToSpeech(this) { if (it == TextToSpeech.SUCCESS) voz.language = Locale("es", "US") }
        requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO, Manifest.permission.READ_CONTACTS), 1)
    }

    override fun onDestroy() {
        oido?.destroy()
        voz.shutdown()
        super.onDestroy()
    }

    private fun decir(frase: String) {
        texto.text = frase
        voz.speak(frase, TextToSpeech.QUEUE_FLUSH, null, "r")
    }

    private fun permitido(p: String) = checkSelfPermission(p) == PackageManager.PERMISSION_GRANTED

    private fun escuchar() {
        if (!permitido(Manifest.permission.RECORD_AUDIO)) return decir("Activa el permiso del micrófono en Ajustes")
        if (!SpeechRecognizer.isRecognitionAvailable(this))
            return decir("Este celular no tiene reconocimiento de voz")
        voz.stop()
        oido?.destroy()
        oido = SpeechRecognizer.createSpeechRecognizer(this).apply {
            setRecognitionListener(object : RecognitionListener {
                override fun onResults(r: Bundle) {
                    val frase = r.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull()
                    if (frase != null) ejecutar(frase)
                }
                override fun onError(error: Int) = decir("No pude escucharte. Error $error")
                override fun onReadyForSpeech(p: Bundle?) { texto.text = "Escuchando…" }
                override fun onBeginningOfSpeech() {}
                override fun onRmsChanged(v: Float) {}
                override fun onBufferReceived(b: ByteArray?) {}
                override fun onEndOfSpeech() {}
                override fun onPartialResults(p: Bundle?) {}
                override fun onEvent(t: Int, p: Bundle?) {}
            })
            startListening(Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
                .putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                .putExtra(RecognizerIntent.EXTRA_LANGUAGE, "es-US")
                .putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE, true))
        }
    }

    private fun limpiar(s: String) = Normalizer.normalize(s.lowercase(), Normalizer.Form.NFD)
        .replace(Regex("\\p{Mn}+"), "").trim()

    private fun ejecutar(frase: String) {
        val mensaje = Regex("(?:manda|mandale|envia|enviale)(?: un)? mensaje a (.+?) (?:que diga|diciendo que|diciendo|que) (.+)", RegexOption.IGNORE_CASE)
        val sinAcentoInicial = frase.replace("á", "a").replace("í", "i").replace("Á", "A").replace("Í", "I")
        val m = mensaje.find(sinAcentoInicial)
        val f = limpiar(frase)
        when {
            m != null -> {
                val (nombre, cuerpo) = m.destructured
                // Se recupera el texto original para conservar los acentos
                mandar(nombre, frase.takeLast(cuerpo.length))
            }
            f.startsWith("abre ") -> abrir(f.removePrefix("abre "))
            f.startsWith("recuerda ") -> {
                val lista = datos.getString("pendientes", "") + "\n" + frase.substringAfter(" ")
                datos.edit().putString("pendientes", lista.trim()).apply()
                decir("Anotado")
            }
            f.contains("pendientes") && f.contains("borra") -> {
                datos.edit().remove("pendientes").apply()
                decir("Pendientes borrados")
            }
            f.contains("pendientes") -> decir(datos.getString("pendientes", null) ?: "No tienes pendientes")
            else -> decir("No entendí: $frase")
        }
    }

    private fun abrir(nombre: String) {
        val apps = packageManager.queryIntentActivities(
            Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER), 0)
        val app = apps.firstOrNull { limpiar(it.loadLabel(packageManager).toString()) == nombre }
            ?: apps.firstOrNull { limpiar(it.loadLabel(packageManager).toString()).contains(nombre) }
        val intent = app?.let { packageManager.getLaunchIntentForPackage(it.activityInfo.packageName) }
            ?: return decir("No encontré la app $nombre")
        startActivity(intent)
    }

    private fun mandar(nombre: String, cuerpo: String) {
        if (!permitido(Manifest.permission.READ_CONTACTS)) return decir("Activa el permiso de contactos en Ajustes")
        val encontrados = mutableListOf<Pair<String, String>>()
        contentResolver.query(Phone.CONTENT_URI, arrayOf(Phone.DISPLAY_NAME, Phone.NUMBER), null, null, null)?.use {
            while (it.moveToNext()) {
                val n = it.getString(0) ?: continue
                val numero = it.getString(1) ?: continue
                if (limpiar(n).contains(limpiar(nombre))) encontrados.add(n to numero)
            }
        }
        val exactos = encontrados.filter { limpiar(it.first) == limpiar(nombre) }
        val contacto = (exactos.ifEmpty { encontrados }).firstOrNull()
            ?: return decir("No encontré a $nombre")
        decir("Mensaje para ${contacto.first}. Revísalo y toca enviar")
        startActivity(Intent(Intent.ACTION_SENDTO, Uri.parse("smsto:" + Uri.encode(contacto.second)))
            .putExtra("sms_body", cuerpo))
    }
}
