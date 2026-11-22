package com.bookie.integrations.outlook;

public interface OutlookAuthorization {

  String getAuthorizationUrl();

  default String getAuthorizationUrl(boolean desktopClient) {
    return getAuthorizationUrl();
  }

  default String getAuthorizationUrl(boolean desktopClient, boolean includeWholeDriveRead) {
    return getAuthorizationUrl(desktopClient);
  }

  default boolean isDesktopClient() {
    return false;
  }

  default boolean consumeDesktopClientFlag() {
    return false;
  }

  default boolean hasWholeDriveRead() {
    return false;
  }

  boolean validateState(String state);

  void handleCallback(String code);

  boolean isConnected();

  String getValidAccessToken();
}
