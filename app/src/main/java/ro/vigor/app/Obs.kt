package ro.vigor.app

import android.os.Handler
import android.os.Looper
import java.util.concurrent.CopyOnWriteArrayList

/** Valoare observabilă minimă; ascultătorii sunt notificați pe firul principal. */
class Obs<T>(initial: T) {
    @Volatile private var v: T = initial
    private val listeners = CopyOnWriteArrayList<(T) -> Unit>()

    var value: T
        get() = v
        set(nv) {
            if (nv == v) return
            v = nv
            if (Looper.myLooper() == Looper.getMainLooper()) listeners.forEach { it(nv) }
            else main.post { listeners.forEach { it(v) } }
        }

    fun observe(l: (T) -> Unit): () -> Unit { listeners.add(l); l(v); return { listeners.remove(l) } }

    companion object { val main = Handler(Looper.getMainLooper()) }
}
