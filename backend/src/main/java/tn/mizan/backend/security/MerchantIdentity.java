package tn.mizan.backend.security;

import org.springframework.http.HttpStatus;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.server.ResponseStatusException;

public final class MerchantIdentity {

    private MerchantIdentity() {}

    public static int userId(Jwt jwt) {
        if (jwt != null) {
            try {
                int id = Integer.parseInt(jwt.getSubject());
                if (id > 0) {
                    return id;
                }
            } catch (NumberFormatException ignored) {
                // A bearer token without a merchant subject cannot select a ledger.
            }
        }
        throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Invalid merchant identity");
    }
}
