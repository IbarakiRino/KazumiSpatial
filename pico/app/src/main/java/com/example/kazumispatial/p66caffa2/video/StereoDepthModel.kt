package com.example.kazumispatial.p66caffa2.video

import android.content.Context
import org.tensorflow.lite.DataType
import org.tensorflow.lite.Interpreter
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.MappedByteBuffer
import java.nio.channels.FileChannel

private const val ZIPDEPTH_ASSET = "stereo_depth/zipdepth_256_int8dr.tflite"
private const val ZIPDEPTH_SIZE_BYTES = 6_302_104L
private const val ZIPDEPTH_SIDE = 256
private const val LITERT_THREADS = 2

/** A single worker owns the interpreter, frame scratch buffers and close operation. */
internal class StereoDepthModel(context: Context) : AutoCloseable {
    val inputWidth = ZIPDEPTH_SIDE
    val inputHeight = ZIPDEPTH_SIDE
    val outputWidth = ZIPDEPTH_SIDE
    val outputHeight = ZIPDEPTH_SIDE

    private val owner = Thread.currentThread()
    private val pixels = inputWidth * inputHeight
    private val rgb = ByteBuffer.allocateDirect(pixels * 3 * Float.SIZE_BYTES).order(ByteOrder.nativeOrder())
    private val inverseDepth = ByteBuffer.allocateDirect(outputWidth * outputHeight * Float.SIZE_BYTES)
        .order(ByteOrder.nativeOrder())
    private val normalized = FloatArray(256) { it / 255f }
    private val rgbFloats = rgb.asFloatBuffer()
    private val outputFloats = inverseDepth.asFloatBuffer()
    private val output = FloatArray(outputWidth * outputHeight)
    private val interpreter = openZipDepth(context)

    /** Result is inverse depth, higher means nearer, and is reused by the next inference. */
    fun infer(rgba: ByteBuffer): FloatArray {
        check(Thread.currentThread() === owner)
        require(rgba.remaining() == pixels * 4) { "ZipDepth requires tightly packed RGBA8 pixels" }

        // The model normalizes internally. Its input is RGB in [0,1], row-major, top row first.
        val source = rgba.duplicate()
        rgbFloats.clear()
        repeat(pixels) {
            rgbFloats.put(normalized[source.get().toInt() and 0xff])
            rgbFloats.put(normalized[source.get().toInt() and 0xff])
            rgbFloats.put(normalized[source.get().toInt() and 0xff])
            source.get() // Ignore alpha.
        }
        rgb.rewind()
        inverseDepth.clear()
        interpreter.run(rgb, inverseDepth)
        outputFloats.rewind()
        outputFloats.get(output)
        return output
    }

    override fun close() {
        check(Thread.currentThread() === owner)
        interpreter.close()
    }
}

private fun openZipDepth(context: Context): Interpreter {
    val options = Interpreter.Options().setNumThreads(LITERT_THREADS).setUseXNNPACK(true)
    val interpreter = Interpreter(mapZipDepthAsset(context), options)
    try {
        val input = interpreter.getInputTensor(0)
        val output = interpreter.getOutputTensor(0)
        check(input.dataType() == DataType.FLOAT32 && input.shape().contentEquals(intArrayOf(1, ZIPDEPTH_SIDE, ZIPDEPTH_SIDE, 3))) {
            "Unexpected ZipDepth input tensor"
        }
        check(output.dataType() == DataType.FLOAT32 && output.shape().contentEquals(intArrayOf(1, ZIPDEPTH_SIDE, ZIPDEPTH_SIDE))) {
            "Unexpected ZipDepth output tensor"
        }
        return interpreter
    } catch (failure: RuntimeException) {
        interpreter.close()
        throw failure
    }
}

private fun mapZipDepthAsset(context: Context): MappedByteBuffer = context.assets.openFd(ZIPDEPTH_ASSET).use { asset ->
    check(asset.declaredLength == ZIPDEPTH_SIZE_BYTES) { "Unexpected ZipDepth asset size" }
    asset.createInputStream().use { stream ->
        stream.channel.map(FileChannel.MapMode.READ_ONLY, asset.startOffset, asset.declaredLength)
    }
}
