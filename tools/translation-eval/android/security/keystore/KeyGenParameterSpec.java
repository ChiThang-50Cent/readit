package android.security.keystore;

import java.security.spec.AlgorithmParameterSpec;

/** Compile-only: the desktop key store already holds its key. */
public final class KeyGenParameterSpec implements AlgorithmParameterSpec {
    public static final class Builder {
        public Builder(String alias, int purposes) {}
        public Builder setKeySize(int size) { return this; }
        public Builder setBlockModes(String mode) { return this; }
        public Builder setEncryptionPaddings(String padding) { return this; }
        public KeyGenParameterSpec build() { return new KeyGenParameterSpec(); }
    }
}
