package androidx.core.app;

/** Tiruan untuk ujian emulator. */
public class CoreComponentFactory extends android.app.AppComponentFactory {
    @Override public android.app.Application instantiateApplication(ClassLoader cl, String name)
            throws InstantiationException, IllegalAccessException, ClassNotFoundException {
        return super.instantiateApplication(cl, name);
    }
}
