package com.ejemplo.chat.ia

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/** Guarda secretos (tokens) cifrados con una clave del Android Keystore que no sale del dispositivo. */
object Secretos {
    private const val ALIAS = "devchat_secretos"
    private const val PREFS = "secretos"

    private fun clave(): SecretKey {
        val ks = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (ks.getKey(ALIAS, null) as? SecretKey)?.let { return it }
        val kg = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
        kg.init(
            KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .build()
        )
        return kg.generateKey()
    }

    fun guardar(c: Context, nombre: String, valor: String) {
        val cifrador = Cipher.getInstance("AES/GCM/NoPadding").apply { init(Cipher.ENCRYPT_MODE, clave()) }
        val cifrado = cifrador.doFinal(valor.toByteArray(Charsets.UTF_8))
        val dato = Base64.encodeToString(cifrador.iv, Base64.NO_WRAP) + ":" + Base64.encodeToString(cifrado, Base64.NO_WRAP)
        c.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString(nombre, dato).apply()
    }

    /** Devuelve null si no existe o no se puede descifrar (por ejemplo, tras restaurar una copia en otro móvil). */
    fun leer(c: Context, nombre: String): String? = try {
        val dato = c.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(nombre, null)
        if (dato == null) null else {
            val (iv, cifrado) = dato.split(":").let { Base64.decode(it[0], Base64.NO_WRAP) to Base64.decode(it[1], Base64.NO_WRAP) }
            val cifrador = Cipher.getInstance("AES/GCM/NoPadding").apply { init(Cipher.DECRYPT_MODE, clave(), GCMParameterSpec(128, iv)) }
            String(cifrador.doFinal(cifrado), Charsets.UTF_8)
        }
    } catch (e: Exception) { null }

    fun borrar(c: Context, nombre: String) {
        c.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().remove(nombre).apply()
    }
}
