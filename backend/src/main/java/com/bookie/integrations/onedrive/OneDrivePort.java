package com.bookie.integrations.onedrive;

import java.io.InputStream;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public interface OneDrivePort {

  Pattern DEFAULT_APPROOT_PATH =
      Pattern.compile("(?i).*(?:/special/approot(?::/|/|$)|:/apps/[^/]+(?:/|$))(.*)");

  OneDriveItem upload(String path, InputStream content);

  List<OneDriveItem> listChildren(String folderPath);

  default List<OneDriveItem> listRootChildren(String folderPath) {
    return List.of();
  }

  default boolean isAppFolderItem(OneDriveItem item) {
    return item != null;
  }

  default Optional<String> appFolderRelativeParentPath(OneDriveItem item) {
    if (item == null || item.parentPath() == null || !isAppFolderItem(item)) {
      return Optional.empty();
    }
    String normalized = item.parentPath().replace('\\', '/');
    while (normalized.endsWith("/")) {
      normalized = normalized.substring(0, normalized.length() - 1);
    }
    Matcher appMatcher = DEFAULT_APPROOT_PATH.matcher(normalized);
    if (appMatcher.matches()) {
      String rel = appMatcher.group(1);
      while (rel.startsWith("/")) {
        rel = rel.substring(1);
      }
      return Optional.of(rel);
    }
    int colonSlash = normalized.indexOf(":/");
    if (colonSlash >= 0) {
      return Optional.of(normalized.substring(colonSlash + 2));
    }
    String lower = normalized.toLowerCase(Locale.ROOT);
    if (lower.startsWith("/drives/")) {
      int itemsIdx = lower.indexOf("/items/");
      if (itemsIdx >= 0) {
        return Optional.of(normalized.substring(itemsIdx + "/items/".length()));
      }
    }
    return Optional.empty();
  }

  List<OneDriveItem> listChildrenById(String itemId);

  Optional<OneDriveItem> getItem(String fileId);

  InputStream download(String fileId);

  void delete(String fileId);

  String ensureFolder(String parentPath, String name);

  void move(String itemId, String destinationFolderId);
}
