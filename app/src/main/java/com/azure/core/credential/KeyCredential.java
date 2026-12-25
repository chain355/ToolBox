package com.azure.core.credential;
public class KeyCredential {
    private final String key;
    public KeyCredential(String key) { this.key = key; }
    public String getKey() { return key; }
}
