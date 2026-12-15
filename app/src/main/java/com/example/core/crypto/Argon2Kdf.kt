package com.example.core.crypto

import org.bouncycastle.crypto.generators.Argon2BytesGenerator
import org.bouncycastle.crypto.params.Argon2Parameters
import java.nio.CharBuffer
import java.nio.charset.StandardCharsets
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Pure-JVM Argon2id key derivation using Bouncy Castle's [Argon2BytesGenerator].
 *
 * Default configuration targets ~0.5 s on Pixel 10a hardware:
 * - Type: Argon2id (hybrid resistance against side-channel and GPU/ASIC attacks)
 * - Version: 1.3
 * - Memory: 64 MB (65,536 KiB)
 * - Iterations: 3
 * - Parallelism: 1
 * - Salt: 16 random bytes
 * - Output: 32 bytes (256-bit key)
 */
@Singleton
class Argon2Kdf @Inject constructor() {

    /**
     * Derives a key of [params.outputLengthBytes] bytes from [secretChars] and [salt].
     *
     * Note: Converts [secretChars] to UTF-8 via [CharBuffer] so no immutable [String] copy
     * is created, and zeroes the temporary UTF-8 byte buffer immediately in `finally`.
     */
    fun deriveKey(
        secretChars: CharArray,
        salt: ByteArray,
        params: KdfParams = KdfParams(),
    ): ByteArray {
        require(salt.size >= 8) { "Argon2id salt must be at least 8 bytes" }
        require(params.outputLengthBytes > 0) { "Derived key length must be positive" }

        // Step 1: Encode secret characters to UTF-8 bytes without allocating an intermediate String.
        val byteBuffer = StandardCharsets.UTF_8.encode(CharBuffer.wrap(secretChars))
        val secretBytes = ByteArray(byteBuffer.remaining())
        byteBuffer.get(secretBytes)
        if (byteBuffer.hasArray()) {
            byteBuffer.array().zeroize()
        }

        // Step 2: Configure Argon2id parameters with explicit salt, memory, iterations, and lanes.
        val argon2Params = Argon2Parameters.Builder(Argon2Parameters.ARGON2_id)
            .withVersion(params.version)
            .withIterations(params.iterations)
            .withMemoryAsKB(params.memoryKb)
            .withParallelism(params.parallelism)
            .withSalt(salt)
            .build()

        val outputKey = ByteArray(params.outputLengthBytes)
        return try {
            // Step 3: Run Bouncy Castle pure-Java Argon2id derivation.
            val generator = Argon2BytesGenerator()
            generator.init(argon2Params)
            generator.generateBytes(secretBytes, outputKey)
            outputKey
        } finally {
            // Step 4: Zero out the encoded password/PIN bytes immediately.
            secretBytes.zeroize()
        }
    }
}
