package io.github.mangi.eta.agent.callai;

import java.util.function.BooleanSupplier;
import kotlin.jvm.functions.Function1;

/** Sherpa JNI looks up invoke(float[]) returning boxed Integer, not the erased INDY method. */
public final class CallAiTtsCallback implements Function1<float[], Integer> {
    private final BooleanSupplier active;

    public CallAiTtsCallback(BooleanSupplier active) {
        this.active = active;
    }

    @Override
    public Integer invoke(float[] samples) {
        return active.getAsBoolean() ? Integer.valueOf(1) : Integer.valueOf(0);
    }
}
