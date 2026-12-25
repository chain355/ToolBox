package com.azure.core.credential;
import java.util.ArrayList;
import java.util.List;
public class TokenRequestContext {
    private final List<String> scopes = new ArrayList<>();
    public TokenRequestContext() {}
    public TokenRequestContext addScopes(String... s) { for (String x : s) scopes.add(x); return this; }
}
