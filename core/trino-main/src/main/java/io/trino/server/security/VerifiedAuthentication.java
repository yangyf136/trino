/*
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */
package io.trino.server.security;

import io.trino.spi.security.Identity;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.ws.rs.container.ContainerRequestContext;

import java.util.Optional;

import static java.util.Objects.requireNonNull;

/**
 * Request-local provenance. A principal alone is insufficient because the insecure
 * authenticator also creates one. Never serialize this evidence or accept it in a header.
 */
public final class VerifiedAuthentication
{
    private static final String ATTRIBUTE = VerifiedAuthentication.class.getName();

    private final String user;

    VerifiedAuthentication(Identity identity)
    {
        user = requireNonNull(identity, "identity is null").getUser();
    }

    static void recordAuthentication(ContainerRequestContext request, Authenticator authenticator, Identity identity)
    {
        if (authenticator instanceof PasswordAuthenticator ||
                authenticator instanceof CertificateAuthenticator ||
                authenticator instanceof KerberosAuthenticator ||
                authenticator instanceof AbstractBearerAuthenticator) {
            request.setProperty(ATTRIBUTE, new VerifiedAuthentication(identity));
        }
    }

    public static Optional<VerifiedAuthentication> fromRequest(HttpServletRequest request)
    {
        return Optional.ofNullable((VerifiedAuthentication) request.getAttribute(ATTRIBUTE));
    }

    public boolean matches(Identity identity)
    {
        return user.equals(identity.getUser());
    }
}
