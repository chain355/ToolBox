package com.azure.core.credential;
import reactor.core.publisher.Mono;
public interface TokenCredential {
    Mono<AccessToken> getToken(TokenRequestContext context);
}
