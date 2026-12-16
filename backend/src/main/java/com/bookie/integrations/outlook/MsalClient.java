package com.bookie.integrations.outlook;

import com.microsoft.aad.msal4j.IAccount;
import com.microsoft.aad.msal4j.IAuthenticationResult;
import java.util.Set;

/**
 * Package-private seam over MSAL's {@code PublicClientApplication} so OAuth state, callback scope
 * exchange, and silent refresh behavior can be unit-tested without {@code sun.misc.Unsafe} or live
 * network metadata calls.
 */
interface MsalClient {

  String authorizationUrl(String redirectUri, Set<String> scopes, String state);

  IAuthenticationResult acquireByCode(String code, String redirectUri, Set<String> scopes)
      throws Exception;

  IAuthenticationResult acquireSilently(Set<String> scopes, IAccount account) throws Exception;

  Set<IAccount> accounts() throws Exception;

  void removeAccount(IAccount account) throws Exception;
}
