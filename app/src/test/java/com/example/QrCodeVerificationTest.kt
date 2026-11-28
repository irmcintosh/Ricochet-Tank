package com.example

import com.google.zxing.BinaryBitmap
import com.google.zxing.DecodeHintType
import com.google.zxing.RGBLuminanceSource
import com.google.zxing.common.BitMatrix
import com.google.zxing.common.HybridBinarizer
import com.google.zxing.qrcode.QRCodeReader
import com.google.zxing.qrcode.decoder.Decoder
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class QrCodeVerificationTest {

  @Test
  fun payloadValidation_acceptsRicochetCodesAndRejectsUnrelatedStrings() {
    assertTrue(isValidRicochetSignalPayload("RT2:eJxLzs8tKEotLs4vygEAGW4Efw"))
    assertTrue(isValidRicochetSignalPayload("RT1:eyJ0IjoibyIsInMiOiJ2PTBcclxuIn0"))
    assertTrue(isValidRicochetSignalPayload("""{"t":"o","s":"v=0\r\no=- 1 2 IN IP4 127.0.0.1"}"""))
    assertFalse(isValidRicochetSignalPayload(""))
    assertFalse(isValidRicochetSignalPayload("https://example.com/unrelated"))
    assertFalse(isValidRicochetSignalPayload("RT2:short"))
  }

  @Test
  fun mpCommsQrEncoder_producesStandardIsoQrCodesDecodableByZxing() {
    val mpCommsFile = locateMpCommsAsset()
    assertTrue("Expected mp_comms.js at ${mpCommsFile.absolutePath}", mpCommsFile.exists())

    val payloads =
      listOf(
        // Version 2 (short payload)
        "RT2:HELLO_WORLD_123",
        // Version 4 (~60 chars)
        "RT2:" + "AbCdEf0123456789-_".repeat(3),
        // Version 7 boundary (~145 chars, exercises 18-bit version info blocks)
        "RT2:" + "xK9mP2qR7vT4wY8zN1bC5dF6gH0jL3sA-_".repeat(4),
        // Realistic WebRTC RT2 Host Offer (~394 chars -> Version 13)
        "RT2:" +
          (0 until 390)
            .map { idx ->
              val alphabet = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789-_"
              alphabet[(idx * 37 + 13) % alphabet.length]
            }
            .joinToString(""),
        // Dense multi-candidate WebRTC RT2 payload (~624 chars -> Version 17)
        "RT2:" +
          (0 until 620)
            .map { idx ->
              val alphabet = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789-_"
              alphabet[(idx * 53 + 7) % alphabet.length]
            }
            .joinToString(""),
      )

    val reader = QRCodeReader()
    val decoder = Decoder()
    val pureHints =
      mapOf(
        DecodeHintType.PURE_BARCODE to true,
        DecodeHintType.CHARACTER_SET to "UTF-8",
      )
    val detectHints =
      mapOf(
        DecodeHintType.TRY_HARDER to true,
        DecodeHintType.CHARACTER_SET to "UTF-8",
      )

    for ((idx, payload) in payloads.withIndex()) {
      val matrixLines = encodeViaNode(mpCommsFile, payload)
      val size = matrixLines.size
      assertTrue("QR matrix should be >= 21x21, got $size", size >= 21)

      // 1) Exact module-grid decode via ZXing Decoder (1-to-1 BitMatrix — verifies ISO format, version, mask, RS ECC, byte stream)
      val rawMatrix = BitMatrix(size, size)
      for (r in 0 until size) {
        val row = matrixLines[r]
        assertEquals("QR row width mismatch", size, row.length)
        for (c in 0 until size) {
          if (row[c] == '1') rawMatrix.set(c, r)
        }
      }
      val rawDecoded = decoder.decode(rawMatrix, detectHints)
      assertEquals(
        "ZXing BitMatrix Decoder mismatch for payload #$idx (len=${payload.length}, ${size}x${size})",
        payload,
        rawDecoded.text,
      )

      // 2) Scaled RGB image with ISO 4-module quiet zone -> QRCodeReader decode
      val quiet = 4
      val scale = 6
      val dim = (size + quiet * 2) * scale
      val pixels = IntArray(dim * dim) { 0xFFFFFFFF.toInt() }
      for (r in 0 until size) {
        val row = matrixLines[r]
        for (c in 0 until size) {
          if (row[c] == '1') {
            val baseX = (c + quiet) * scale
            val baseY = (r + quiet) * scale
            for (dy in 0 until scale) {
              val offset = (baseY + dy) * dim + baseX
              for (dx in 0 until scale) {
                pixels[offset + dx] = 0xFF000000.toInt()
              }
            }
          }
        }
      }

      val source = RGBLuminanceSource(dim, dim, pixels)
      val readerResult = reader.decode(BinaryBitmap(HybridBinarizer(source)), pureHints)
      assertEquals(
        "ZXing QRCodeReader mismatch for payload #$idx (len=${payload.length}, ${size}x${size})",
        payload,
        readerResult.text,
      )
    }
  }

  private fun locateMpCommsAsset(): File {
    val candidates =
      listOf(
        File("src/main/assets/mp_comms.js"),
        File("app/src/main/assets/mp_comms.js"),
      )
    return candidates.firstOrNull { it.exists() } ?: candidates.first()
  }

  private fun encodeViaNode(mpCommsFile: File, payload: String): List<String> {
    val script =
      """
      const fs = require('fs');
      const vm = require('vm');
      const code = fs.readFileSync(process.argv[1], 'utf8');
      const sandbox = { window: {}, TextEncoder, TextDecoder };
      vm.runInNewContext(code, sandbox);
      const qr = sandbox.window.RicochetComms.encodeQr(process.argv[2]);
      if (!qr) process.exit(2);
      for (let r = 0; r < qr.size; r++) {
        let line = '';
        for (let c = 0; c < qr.size; c++) line += qr.mod[r][c] === 1 ? '1' : '0';
        process.stdout.write(line + '\n');
      }
      """
        .trimIndent()

    val process =
      ProcessBuilder("node", "-e", script, mpCommsFile.absolutePath, payload)
        .redirectErrorStream(true)
        .start()
    val output = process.inputStream.bufferedReader().readText()
    val exitCode = process.waitFor()
    assertEquals("Node QR encoder failed (exit=$exitCode): $output", 0, exitCode)
    return output.lines().filter { it.isNotEmpty() }
  }
}
