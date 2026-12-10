package wrench.wssfl.spotify

import com.sun.jna.Function
import com.sun.jna.Memory
import com.sun.jna.Native
import com.sun.jna.NativeLibrary
import com.sun.jna.Pointer
import com.sun.jna.WString
import com.sun.jna.ptr.IntByReference
import com.sun.jna.ptr.LongByReference
import com.sun.jna.ptr.PointerByReference

/**
 * A failure of a WinRT call, carrying the HRESULT so the log says what Windows complained about.
 */
internal class WinRtException(message: String) : Exception(message)

/**
 * The thin WinRT layer: activation, HSTRING handling and raw COM vtable dispatch.
 *
 * Every slot number below counts from 0 = QueryInterface, 1 = AddRef, 2 = Release,
 * 3..5 = IInspectable, so the first method of an interface is slot 6.
 *
 * Must only be used on the thread that called [roInitialize].
 */
internal object WinRt {

    const val S_OK = 0
    const val S_FALSE = 1
    const val RPC_E_CHANGED_MODE = 0x80010106.toInt()

    private const val METHOD_TIMEOUT_NANOS = 4_000_000_000L
    private const val ASYNC_POLL_MILLIS = 10L
    private const val ALT_CONVENTION = 63

    private val combase: NativeLibrary by lazy { NativeLibrary.getInstance("combase") }

    private val roInitialize: Function by lazy { combase.getFunction("RoInitialize") }
    private val roUninitialize: Function by lazy { combase.getFunction("RoUninitialize") }
    private val roGetActivationFactory: Function by lazy { combase.getFunction("RoGetActivationFactory") }
    private val windowsCreateString: Function by lazy { combase.getFunction("WindowsCreateString") }
    private val windowsGetStringRawBuffer: Function by lazy { combase.getFunction("WindowsGetStringRawBuffer") }
    private val windowsDeleteString: Function by lazy { combase.getFunction("WindowsDeleteString") }

    val iidAsyncInfo: Memory = guid("00000036-0000-0000-C000-000000000046")
    val iidSessionManagerStatics: Memory = guid("2050C4EE-11A0-57DE-AED7-C97C70338245")

    /** Windows.Storage.Streams.IRandomAccessStream. */
    private val iidRandomAccessStream: Memory = guid("905A0FE1-BC53-11DF-8C49-001E4FC686DA")

    /** Windows.Storage.Streams.IInputStream. */
    private val iidInputStream: Memory = guid("905A0FE2-BC53-11DF-8C49-001E4FC686DA")

    /** Windows.Storage.Streams.IBufferByteAccess, the raw bytes behind an IBuffer. */
    private val iidBufferByteAccess: Memory = guid("905A0FEF-BC53-11DF-8C49-001E4FC686DA")

    /** Windows.Storage.Streams.IBufferFactory. */
    private val iidBufferFactory: Memory = guid("71AF914D-C10F-484B-BC50-14BC623B3A27")

    /** 100 ns ticks between 1601-01-01 (WinRT time) and 1970-01-01 (Unix time). */
    private const val WINDOWS_EPOCH_TICKS = 116_444_736_000_000_000L

    fun nowTicks(): Long = System.currentTimeMillis() * 10_000L + WINDOWS_EPOCH_TICKS

    /**
     * Builds a 16 byte GUID in native byte order.
     */
    fun guid(text: String): Memory {
        val parts = text.removePrefix("{").removeSuffix("}").split('-')
        require(parts.size == 5) { "bad GUID: $text" }

        val memory = Memory(16)
        memory.setInt(0L, parts[0].toLong(16).toInt())
        memory.setShort(4L, parts[1].toInt(16).toShort())
        memory.setShort(6L, parts[2].toInt(16).toShort())

        for (index in 0 until 2) {
            memory.setByte((8 + index).toLong(), parts[3].substring(index * 2, index * 2 + 2).toInt(16).toByte())
        }
        for (index in 0 until 6) {
            memory.setByte((10 + index).toLong(), parts[4].substring(index * 2, index * 2 + 2).toInt(16).toByte())
        }

        return memory
    }

    fun roInitialize(): Boolean {
        val result = roInitialize.invokeInt(arrayOf<Any>(1))
        // S_FALSE means this thread was already initialised, which is fine.
        return result == S_OK || result == S_FALSE || result == RPC_E_CHANGED_MODE
    }

    fun roUninitialize() {
        roUninitialize.invokeInt(emptyArray())
    }

    private fun method(receiver: Pointer, slot: Int): Function = Function.getFunction(
        receiver.getPointer(0).getPointer(slot.toLong() * Native.POINTER_SIZE),
        ALT_CONVENTION,
    )

    /**
     * Calls [slot] on [receiver] and returns the HRESULT. [args] are the arguments after `this`.
     */
    fun call(receiver: Pointer, slot: Int, vararg args: Any?): Int {
        val all = arrayOfNulls<Any>(args.size + 1)
        all[0] = receiver
        args.forEachIndexed { index, arg -> all[index + 1] = arg }
        return method(receiver, slot).invokeInt(all)
    }

    fun release(pointer: Pointer?) {
        if (pointer == null || pointer == Pointer.NULL) {
            return
        }
        call(pointer, 2)
    }

    fun createString(value: String): Pointer {
        val out = PointerByReference()
        val result = windowsCreateString.invokeInt(arrayOf<Any>(WString(value), value.length, out))

        if (result < 0 || out.value == null) {
            throw WinRtException("WindowsCreateString failed (0x%08X)".format(result))
        }

        return out.value
    }

    /**
     * Reads and frees a HSTRING. Returns null when the string is longer than [maxChars], so oversized
     * values are rejected instead of silently cut.
     */
    fun takeString(value: Pointer?, maxChars: Int): String? {
        if (value == null || value == Pointer.NULL) {
            return null
        }

        try {
            val length = IntByReference()
            val buffer = windowsGetStringRawBuffer.invokePointer(arrayOf<Any>(value, length))
            val chars = length.value

            if (chars > maxChars) {
                return null
            }
            if (chars <= 0 || buffer == null) {
                return ""
            }

            return buffer.getWideString(0)
        } finally {
            windowsDeleteString.invokeInt(arrayOf<Any>(value))
        }
    }

    /**
     * Reads a HSTRING property through a COM getter, see [takeString] for the size limit.
     */
    fun stringProperty(receiver: Pointer, slot: Int, maxChars: Int): String? {
        val out = PointerByReference()
        if (call(receiver, slot, out) < 0) {
            return null
        }

        return takeString(out.value, maxChars)
    }

    fun longProperty(receiver: Pointer, slot: Int): Long? {
        val out = LongByReference()
        if (call(receiver, slot, out) < 0) {
            return null
        }

        return out.value
    }

    fun intProperty(receiver: Pointer, slot: Int): Int? {
        val out = IntByReference()
        if (call(receiver, slot, out) < 0) {
            return null
        }

        return out.value
    }

    /**
     * Reads an object property through a COM getter, for interfaces like `IRandomAccessStreamReference`.
     */
    fun objectProperty(receiver: Pointer, slot: Int): Pointer? {
        val out = PointerByReference()
        if (call(receiver, slot, out) < 0) {
            return null
        }

        return out.value
    }

    fun activationFactory(classId: String, iid: Memory): Pointer? {
        val name = createString(classId)

        try {
            val out = PointerByReference()
            if (roGetActivationFactory.invokeInt(arrayOf<Any>(name, iid, out)) < 0) {
                return null
            }

            return out.value
        } finally {
            windowsDeleteString.invokeInt(arrayOf<Any>(name))
        }
    }

    /**
     * Waits for an [IAsyncOperation] and returns its result, polling IAsyncInfo.Status every 10 ms.
     * The HRESULT of a failed operation is part of the exception message.
     */
    fun await(operation: Pointer): Pointer? {
        val deadline = System.nanoTime() + METHOD_TIMEOUT_NANOS
        val asyncInfoRef = PointerByReference()

        if (call(operation, 0, iidAsyncInfo, asyncInfoRef) < 0) {
            return null
        }

        val asyncInfo = asyncInfoRef.value ?: return null

        try {
            while (System.nanoTime() < deadline) {
                when (intProperty(asyncInfo, 7)) {
                    1 -> return results(operation)
                    2 -> return null
                    3 -> throw WinRtException(
                        "WinRT operation failed (0x%08X)".format(intProperty(asyncInfo, 8) ?: 0),
                    )
                }

                Thread.sleep(ASYNC_POLL_MILLIS)
            }

            throw WinRtException("WinRT operation timed out")
        } finally {
            release(asyncInfo)
        }
    }

    private fun results(operation: Pointer): Pointer? {
        val out = PointerByReference()

        if (call(operation, 8, out) < 0) {
            return null
        }

        return out.value
    }

    /**
     * Reads the whole stream behind a `IRandomAccessStreamReference` into memory.
     *
     * Returns null when the reference is empty, the stream is larger than [maxBytes], or Windows
     * refuses the read. The read goes through `IInputStream.ReadAsync`, whose result is the caller's
     * own buffer, so no async result call is needed - only the IAsyncInfo status is polled.
     */
    fun readStream(reference: Pointer, maxBytes: Int): ByteArray? {
        val openRef = PointerByReference()

        // Slot 6: IRandomAccessStreamReference.OpenReadAsync.
        if (call(reference, 6, openRef) < 0) {
            return null
        }

        val operation = openRef.value ?: return null
        var stream: Pointer? = null
        var randomAccess: Pointer? = null

        try {
            stream = await(operation) ?: return null
            randomAccess = queryInterface(stream, iidRandomAccessStream) ?: return null

            // Slot 6 of IRandomAccessStream: get_Size, an UInt64.
            val size = ulongProperty(randomAccess, 6) ?: return null
            if (size <= 0L || size > maxBytes) {
                return null
            }

            return readAll(stream, size.toInt())
        } finally {
            release(randomAccess)
            release(stream)
            release(operation)
        }
    }

    private fun readAll(stream: Pointer, size: Int): ByteArray? {
        var buffer: Pointer? = null
        var input: Pointer? = null
        var operation: Pointer? = null

        try {
            buffer = createBuffer(size) ?: return null
            input = queryInterface(stream, iidInputStream) ?: return null

            val operationRef = PointerByReference()

            // Slot 6 of IInputStream: ReadAsync(buffer, count, options).
            if (call(input, 6, buffer, size, 0, operationRef) < 0) {
                return null
            }

            operation = operationRef.value ?: return null
            if (!awaitStatus(operation)) {
                return null
            }

            return bufferBytes(buffer)
        } finally {
            release(operation)
            release(input)
            release(buffer)
        }
    }

    private fun createBuffer(capacity: Int): Pointer? {
        val factory = activationFactory("Windows.Storage.Streams.Buffer", iidBufferFactory) ?: return null

        try {
            val out = PointerByReference()

            // Slot 6: IBufferFactory.Create.
            if (call(factory, 6, capacity, out) < 0) {
                return null
            }

            return out.value
        } finally {
            release(factory)
        }
    }

    private fun bufferBytes(buffer: Pointer): ByteArray? {
        // Slot 7 of IBuffer: get_Length.
        val length = intProperty(buffer, 7) ?: return null
        if (length <= 0) {
            return null
        }

        val access = queryInterface(buffer, iidBufferByteAccess) ?: return null

        try {
            val out = PointerByReference()

            // Slot 3: IBufferByteAccess.Buffer, right after the three IUnknown slots.
            if (call(access, 3, out) < 0) {
                return null
            }

            val data = out.value ?: return null
            return data.getByteArray(0, length)
        } finally {
            release(access)
        }
    }

    /**
     * Waits for an operation through IAsyncInfo alone. Used for the progress based async types, whose
     * result slot differs from `IAsyncOperation`; a stream read fills the caller's buffer itself.
     */
    private fun awaitStatus(operation: Pointer): Boolean {
        val deadline = System.nanoTime() + METHOD_TIMEOUT_NANOS
        val asyncInfoRef = PointerByReference()

        if (call(operation, 0, iidAsyncInfo, asyncInfoRef) < 0) {
            return false
        }

        val asyncInfo = asyncInfoRef.value ?: return false

        try {
            while (System.nanoTime() < deadline) {
                when (intProperty(asyncInfo, 7)) {
                    1 -> return true
                    2, 3 -> return false
                }

                Thread.sleep(ASYNC_POLL_MILLIS)
            }

            return false
        } finally {
            release(asyncInfo)
        }
    }

    private fun queryInterface(pointer: Pointer, iid: Memory): Pointer? {
        val out = PointerByReference()

        if (call(pointer, 0, iid, out) < 0) {
            return null
        }

        return out.value
    }

    private fun ulongProperty(receiver: Pointer, slot: Int): Long? {
        val out = LongByReference()
        if (call(receiver, slot, out) < 0) {
            return null
        }

        return out.value
    }

}
