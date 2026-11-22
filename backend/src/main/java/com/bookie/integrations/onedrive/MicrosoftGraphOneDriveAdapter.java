package com.bookie.integrations.onedrive;

import com.bookie.integrations.IntegrationException;
import com.bookie.integrations.IntegrationFailureKind;
import com.bookie.integrations.MicrosoftGraphFailures;
import com.microsoft.graph.models.DriveItem;
import com.microsoft.graph.models.Folder;
import com.microsoft.graph.models.ItemReference;
import com.microsoft.graph.serviceclient.GraphServiceClient;
import com.microsoft.kiota.ApiException;
import java.io.InputStream;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Optional;
import java.util.regex.Pattern;
import lombok.RequiredArgsConstructor;
import org.apache.commons.lang3.StringUtils;
import org.springframework.stereotype.Component;

@Component
@RequiredArgsConstructor
public class MicrosoftGraphOneDriveAdapter implements OneDrivePort {

  private static final String APP_ROOT_SPECIAL_NAME = "approot";
  private static final String LEGACY_BOOKIE_PREFIX = "bookie/";
  private static final Pattern MULTIPLE_SLASHES = Pattern.compile("/+");

  private final GraphServiceClient graphClient;

  @Override
  public OneDriveItem upload(String path, InputStream content) {
    String appPath = toAppRelativePath(path);
    Objects.requireNonNull(content, "content");
    String driveId = driveId();
    AppRoot appRoot = appRoot(driveId);
    try {
      return toItem(
          graphClient
              .drives()
              .byDriveId(driveId)
              .items()
              .byDriveItemId(appRoot.id() + ":/" + appPath + ":")
              .content()
              .put(content),
          "upload OneDrive item");
    } catch (ApiException e) {
      throw MicrosoftGraphFailures.from("upload OneDrive item", e);
    }
  }

  @Override
  public List<OneDriveItem> listChildren(String folderPath) {
    String appPath = toAppRelativeFolderPath(folderPath);
    String driveId = driveId();
    AppRoot appRoot = appRoot(driveId);
    String selector = appPath.isEmpty() ? appRoot.id() : appRoot.id() + ":/" + appPath + ":";
    return listItemChildren(driveId, selector, "list OneDrive folder");
  }

  @Override
  public List<OneDriveItem> listRootChildren(String folderPath) {
    String normalizedPath = normalizePath(folderPath);
    String driveId = driveId();
    return listItemChildren(driveId, "root:/" + normalizedPath + ":", "list OneDrive root folder");
  }

  @Override
  public boolean isAppFolderItem(OneDriveItem item) {
    return extractAppFolderRelativeParentPath(item).isPresent();
  }

  @Override
  public Optional<String> appFolderRelativeParentPath(OneDriveItem item) {
    return extractAppFolderRelativeParentPath(item);
  }

  private Optional<String> extractAppFolderRelativeParentPath(OneDriveItem item) {
    if (item == null || StringUtils.isBlank(item.parentPath())) {
      return Optional.empty();
    }
    String decodedParent = decodePercentPath(item.parentPath().replace('\\', '/'));
    while (decodedParent.endsWith("/")) {
      decodedParent = decodedParent.substring(0, decodedParent.length() - 1);
    }
    String lowerParent = decodedParent.toLowerCase(Locale.ROOT);
    int specialIdx = lowerParent.indexOf("/special/approot");
    if (specialIdx >= 0) {
      String suffix = decodedParent.substring(specialIdx + "/special/approot".length());
      if (suffix.isEmpty()) {
        return Optional.of("");
      }
      if (suffix.startsWith(":/")) {
        return Optional.of(suffix.substring(2));
      }
      if (suffix.startsWith(":")) {
        return Optional.of(suffix.substring(1));
      }
      if (suffix.startsWith("/")) {
        return Optional.of(suffix.substring(1));
      }
    }
    String driveId = driveId();
    AppRoot appRoot = appRoot(driveId);
    if (StringUtils.isNotBlank(appRoot.fullPath())) {
      String decodedAppRoot = decodePercentPath(appRoot.fullPath());
      while (decodedAppRoot.endsWith("/")) {
        decodedAppRoot = decodedAppRoot.substring(0, decodedAppRoot.length() - 1);
      }
      String lowerAppRoot = decodedAppRoot.toLowerCase(Locale.ROOT);
      if (lowerParent.equals(lowerAppRoot)) {
        return Optional.of("");
      }
      if (lowerParent.startsWith(lowerAppRoot + "/")) {
        return Optional.of(decodedParent.substring(decodedAppRoot.length() + 1));
      }
      if (lowerParent.startsWith(lowerAppRoot + ":/")) {
        return Optional.of(decodedParent.substring(decodedAppRoot.length() + 2));
      }
      if (lowerParent.startsWith(lowerAppRoot + ":")) {
        return Optional.of(decodedParent.substring(decodedAppRoot.length() + 1));
      }
    }
    return Optional.empty();
  }

  private List<OneDriveItem> listItemChildren(String driveId, String itemSelector, String op) {
    try {
      var response =
          graphClient
              .drives()
              .byDriveId(driveId)
              .items()
              .byDriveItemId(itemSelector)
              .children()
              .get(config ->
                  Objects.requireNonNull(config.queryParameters).orderby =
                      new String[] {"lastModifiedDateTime desc"});
      return Optional.ofNullable(response).map(value -> value.getValue()).orElse(List.of()).stream()
          .filter(Objects::nonNull)
          .map(MicrosoftGraphOneDriveAdapter::toItem)
          .toList();
    } catch (ApiException e) {
      IntegrationException failure = MicrosoftGraphFailures.from(op, e);
      if (failure.getKind() == IntegrationFailureKind.NOT_FOUND) {
        return List.of();
      }
      throw failure;
    }
  }

  @Override
  public List<OneDriveItem> listChildrenById(String itemId) {
    try {
      var response =
          graphClient
              .drives()
              .byDriveId(driveId())
              .items()
              .byDriveItemId(requireIdentifier(itemId, "itemId"))
              .children()
              .get();
      return Optional.ofNullable(response).map(value -> value.getValue()).orElse(List.of()).stream()
          .filter(Objects::nonNull)
          .map(MicrosoftGraphOneDriveAdapter::toItem)
          .toList();
    } catch (ApiException e) {
      IntegrationException failure = MicrosoftGraphFailures.from("list OneDrive item children", e);
      if (failure.getKind() == IntegrationFailureKind.NOT_FOUND) {
        return List.of();
      }
      throw failure;
    }
  }

  @Override
  public Optional<OneDriveItem> getItem(String fileId) {
    try {
      return Optional.ofNullable(
              graphClient
                  .drives()
                  .byDriveId(driveId())
                  .items()
                  .byDriveItemId(requireIdentifier(fileId, "fileId"))
                  .get())
          .map(MicrosoftGraphOneDriveAdapter::toItem);
    } catch (ApiException e) {
      IntegrationException failure = MicrosoftGraphFailures.from("get OneDrive item", e);
      if (failure.getKind() == IntegrationFailureKind.NOT_FOUND) {
        return Optional.empty();
      }
      throw failure;
    }
  }

  @Override
  public InputStream download(String fileId) {
    try {
      return graphClient
          .drives()
          .byDriveId(driveId())
          .items()
          .byDriveItemId(requireIdentifier(fileId, "fileId"))
          .content()
          .get();
    } catch (ApiException e) {
      throw MicrosoftGraphFailures.from("download OneDrive item", e);
    }
  }

  @Override
  public void delete(String fileId) {
    try {
      graphClient
          .drives()
          .byDriveId(driveId())
          .items()
          .byDriveItemId(requireIdentifier(fileId, "fileId"))
          .delete();
    } catch (ApiException e) {
      throw MicrosoftGraphFailures.from("delete OneDrive item", e);
    }
  }

  @Override
  public String ensureFolder(String parentPath, String name) {
    String appParent = toAppRelativeFolderPath(parentPath);
    String normalizedName = normalizeSegment(name, "name");
    String driveId = driveId();
    AppRoot appRoot = appRoot(driveId);

    String currentParentId = appRoot.id();
    String accumulated = "";
    for (String segment : appParent.split("/")) {
      if (segment.isBlank()) {
        continue;
      }
      accumulated = accumulated.isEmpty() ? segment : accumulated + "/" + segment;
      currentParentId =
          ensureChildFolder(driveId, appRoot.id(), currentParentId, accumulated, segment);
    }
    String fullAppPath =
        accumulated.isEmpty() ? normalizedName : accumulated + "/" + normalizedName;
    return ensureChildFolder(driveId, appRoot.id(), currentParentId, fullAppPath, normalizedName);
  }

  private String ensureChildFolder(
      String driveId,
      String appRootId,
      String parentItemId,
      String fullAppRelativePath,
      String segmentName) {
    Optional<OneDriveItem> existing = getItemByAppPath(driveId, appRootId, fullAppRelativePath);
    if (existing.isPresent()) {
      if (!existing.get().folder()) {
        throw IntegrationException.builder()
            .kind(IntegrationFailureKind.CONFLICT)
            .message("OneDrive destination exists but is not a folder")
            .build();
      }
      return existing.get().id();
    }
    DriveItem folder = new DriveItem();
    folder.setName(segmentName);
    folder.setFolder(new Folder());
    try {
      DriveItem created =
          graphClient
              .drives()
              .byDriveId(driveId)
              .items()
              .byDriveItemId(parentItemId)
              .children()
              .post(folder);
      return toItem(created, "create OneDrive folder").id();
    } catch (ApiException e) {
      throw MicrosoftGraphFailures.from("create OneDrive folder", e);
    }
  }

  @Override
  public void move(String itemId, String destinationFolderId) {
    DriveItem update = new DriveItem();
    ItemReference parent = new ItemReference();
    parent.setId(requireIdentifier(destinationFolderId, "destinationFolderId"));
    update.setParentReference(parent);
    try {
      graphClient
          .drives()
          .byDriveId(driveId())
          .items()
          .byDriveItemId(requireIdentifier(itemId, "itemId"))
          .patch(update);
    } catch (ApiException e) {
      throw MicrosoftGraphFailures.from("move OneDrive item", e);
    }
  }

  private Optional<OneDriveItem> getItemByAppPath(
      String driveId, String appRootId, String appRelativePath) {
    try {
      return Optional.ofNullable(
              graphClient
                  .drives()
                  .byDriveId(driveId)
                  .items()
                  .byDriveItemId(appRootId + ":/" + appRelativePath + ":")
                  .get())
          .map(MicrosoftGraphOneDriveAdapter::toItem);
    } catch (ApiException e) {
      IntegrationException failure = MicrosoftGraphFailures.from("get OneDrive path", e);
      if (failure.getKind() == IntegrationFailureKind.NOT_FOUND) {
        return Optional.empty();
      }
      throw failure;
    }
  }

  private AppRoot appRoot(String driveId) {
    try {
      DriveItem root =
          graphClient
              .drives()
              .byDriveId(driveId)
              .special()
              .byDriveItemId(APP_ROOT_SPECIAL_NAME)
              .get();
      if (root == null || StringUtils.isBlank(root.getId())) {
        throw MicrosoftGraphFailures.invalidResponse("resolve OneDrive app folder");
      }
      String parentPath =
          Optional.ofNullable(root.getParentReference()).map(ItemReference::getPath).orElse(null);
      String fullPath =
          StringUtils.isNotBlank(parentPath) && StringUtils.isNotBlank(root.getName())
              ? parentPath.replace('\\', '/') + "/" + root.getName()
              : null;
      return new AppRoot(root.getId(), fullPath);
    } catch (ApiException e) {
      throw MicrosoftGraphFailures.from("resolve OneDrive app folder", e);
    }
  }

  static String toAppRelativePath(String path) {
    String rel = toAppRelativeFolderPath(path);
    if (rel.isEmpty()) {
      throw new IllegalArgumentException("OneDrive app-folder path must name a subfolder or item");
    }
    return rel;
  }

  static String toAppRelativeFolderPath(String path) {
    String normalized = normalizePath(path);
    if (normalized.equalsIgnoreCase("bookie")) {
      return "";
    }
    if (normalized.regionMatches(true, 0, LEGACY_BOOKIE_PREFIX, 0, LEGACY_BOOKIE_PREFIX.length())) {
      return normalized.substring(LEGACY_BOOKIE_PREFIX.length());
    }
    return normalized;
  }

  private static String decodePercentPath(String rawPath) {
    // Preserve literal '+' characters while decoding %XX UTF-8 escapes emitted in
    // ItemReference.path
    try {
      return URLDecoder.decode(rawPath.replace("+", "%2B"), StandardCharsets.UTF_8);
    } catch (IllegalArgumentException ignored) {
      return rawPath;
    }
  }

  private record AppRoot(String id, String fullPath) {}

  private String driveId() {
    try {
      var drive = graphClient.me().drive().get();
      if (drive == null || StringUtils.isBlank(drive.getId())) {
        throw MicrosoftGraphFailures.invalidResponse("resolve OneDrive");
      }
      return drive.getId();
    } catch (ApiException e) {
      throw MicrosoftGraphFailures.from("resolve OneDrive", e);
    }
  }

  private static OneDriveItem toItem(DriveItem item, String operation) {
    if (item == null || StringUtils.isBlank(item.getId())) {
      throw MicrosoftGraphFailures.invalidResponse(operation);
    }
    return toItem(item);
  }

  private static OneDriveItem toItem(DriveItem item) {
    return new OneDriveItem(
        item.getId(),
        item.getName(),
        Optional.ofNullable(item.getSize()).orElse(0L),
        Optional.ofNullable(item.getLastModifiedDateTime()).map(Object::toString).orElse(""),
        Optional.ofNullable(item.getCreatedDateTime()).map(Object::toString).orElse(null),
        item.getWebUrl(),
        Optional.ofNullable(item.getParentReference()).map(ItemReference::getPath).orElse(null),
        item.getFolder() != null);
  }

  private static String normalizePath(String path) {
    if (StringUtils.isBlank(path)) {
      throw new IllegalArgumentException("OneDrive path must not be blank");
    }
    String normalized = MULTIPLE_SLASHES.matcher(path.trim().replace('\\', '/')).replaceAll("/");
    while (normalized.startsWith("/")) {
      normalized = normalized.substring(1);
    }
    while (normalized.endsWith("/")) {
      normalized = normalized.substring(0, normalized.length() - 1);
    }
    if (normalized.isBlank()
        || Arrays.stream(normalized.split("/"))
            .anyMatch(seg -> seg.equals(".") || seg.equals(".."))) {
      throw new IllegalArgumentException("OneDrive path must stay under its configured root");
    }
    return normalized;
  }

  private static String normalizeSegment(String value, String field) {
    String normalized = requireIdentifier(value, field);
    if (normalized.contains("/") || normalized.contains("\\") || normalized.equals("..")) {
      throw new IllegalArgumentException(field + " must be a single path segment");
    }
    return normalized;
  }

  private static String requireIdentifier(String value, String field) {
    if (StringUtils.isBlank(value)) {
      throw new IllegalArgumentException(field + " must not be blank");
    }
    return value;
  }
}
