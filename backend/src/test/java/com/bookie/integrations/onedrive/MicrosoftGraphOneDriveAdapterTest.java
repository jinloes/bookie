package com.bookie.integrations.onedrive;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.bookie.integrations.IntegrationException;
import com.bookie.integrations.IntegrationFailureKind;
import com.microsoft.graph.models.Drive;
import com.microsoft.graph.models.DriveItem;
import com.microsoft.graph.models.DriveItemCollectionResponse;
import com.microsoft.graph.models.Folder;
import com.microsoft.graph.models.ItemReference;
import com.microsoft.graph.serviceclient.GraphServiceClient;
import com.microsoft.kiota.ApiException;
import com.microsoft.kiota.HttpMethod;
import com.microsoft.kiota.RequestAdapter;
import com.microsoft.kiota.RequestInformation;
import com.microsoft.kiota.serialization.Parsable;
import com.microsoft.kiota.serialization.ParsableFactory;
import com.microsoft.kiota.serialization.SerializationWriterFactory;
import java.io.ByteArrayInputStream;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Supplier;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class MicrosoftGraphOneDriveAdapterTest {

  private RecordingRequestAdapter requestAdapter;
  private MicrosoftGraphOneDriveAdapter adapter;

  @BeforeEach
  void setUp() throws Exception {
    requestAdapter = new RecordingRequestAdapter();
    Drive drive = new Drive();
    drive.setId("drive-1");
    requestAdapter.whenRequest(HttpMethod.GET, "/users/TokenToReplace/drive", () -> drive);

    DriveItem appRoot = folder("approot-id", "Bookie");
    ItemReference appRootParent = new ItemReference();
    appRootParent.setPath("/drive/root:/Apps");
    appRoot.setParentReference(appRootParent);
    requestAdapter.whenRequest(HttpMethod.GET, "/drives/drive-1/special/approot", () -> appRoot);

    adapter = new MicrosoftGraphOneDriveAdapter(new GraphServiceClient(requestAdapter));
  }

  @Test
  void listsManagedItemsUnderAppRootStrippingLeadingBookiePrefixAndOrderingByModified() {
    requestAdapter.whenRequest(
        HttpMethod.GET,
        "/drives/drive-1/items/approot-id%3A%2Ftaxes%3A/children",
        () -> response(folder("folder-1", "2026"), file("file-1", "receipt.pdf")));

    List<OneDriveItem> result = adapter.listChildren("/bookie/taxes");

    assertThat(result)
        .extracting(OneDriveItem::id, OneDriveItem::name, OneDriveItem::folder)
        .containsExactly(
            org.assertj.core.groups.Tuple.tuple("folder-1", "2026", true),
            org.assertj.core.groups.Tuple.tuple("file-1", "receipt.pdf", false));
    assertThat(requestAdapter.recordedUris())
        .anySatisfy(uri ->
            assertThat(uri.toString())
                .contains("/drives/drive-1/items/approot-id%3A%2Ftaxes%3A/children")
                .contains("%24orderby=lastModifiedDateTime%20desc"));
  }

  @Test
  void listsExternalImportFoldersAgainstDriveRootInsteadOfAppRoot() {
    requestAdapter.whenRequest(
        HttpMethod.GET,
        "/drives/drive-1/items/root%3A%2FScans%2FReceipts%3A/children",
        () -> response(file("scan-1", "scan.pdf")));

    List<OneDriveItem> result = adapter.listRootChildren("Scans/Receipts");

    assertThat(result).singleElement().extracting(OneDriveItem::id).isEqualTo("scan-1");
  }

  @Test
  void uploadsManagedFilesUnderAppRoot() {
    requestAdapter.whenRequest(
        HttpMethod.PUT,
        "/drives/drive-1/items/approot-id%3A%2Fbackups%2Fbookie-1.bookiebak%3A/content",
        () -> file("up-1", "bookie-1.bookiebak"));

    OneDriveItem uploaded =
        adapter.upload(
            "bookie/backups/bookie-1.bookiebak",
            new ByteArrayInputStream("enc".getBytes(StandardCharsets.UTF_8)));

    assertThat(uploaded.id()).isEqualTo("up-1");
  }

  @Test
  void createsMissingIntermediateAndTargetFoldersUnderAppRoot() {
    requestAdapter.whenError(HttpMethod.GET, "/drives/drive-1/items/approot-id%3A%2Ftaxes%3A", 404);
    requestAdapter.whenRequest(
        HttpMethod.POST,
        "/drives/drive-1/items/approot-id/children",
        () -> folder("taxes-id", "taxes"));
    requestAdapter.whenError(
        HttpMethod.GET, "/drives/drive-1/items/approot-id%3A%2Ftaxes%2F2026%3A", 404);
    requestAdapter.whenRequest(
        HttpMethod.POST,
        "/drives/drive-1/items/taxes-id/children",
        () -> folder("year-2026-id", "2026"));

    assertThat(adapter.ensureFolder("bookie/taxes", "2026")).isEqualTo("year-2026-id");
  }

  @Test
  void distinguishesAppFolderItemsFromExternalRootItems() {
    OneDriveItem inApps =
        OneDriveItem.builder().id("1").parentPath("/drive/root:/Apps/Bookie/backups").build();
    OneDriveItem inSpecial =
        OneDriveItem.builder().id("2").parentPath("/drive/special/approot:/receipts/2026").build();
    OneDriveItem outside =
        OneDriveItem.builder().id("3").parentPath("/drive/root:/Scans/backups").build();

    assertThat(adapter.isAppFolderItem(inApps)).isTrue();
    assertThat(adapter.isAppFolderItem(inSpecial)).isTrue();
    assertThat(adapter.isAppFolderItem(outside)).isFalse();
  }

  @Test
  void returnsEmptyWhenARequestedItemDoesNotExist() {
    requestAdapter.whenError(HttpMethod.GET, "/drives/drive-1/items/missing", 404);

    assertThat(adapter.getItem("missing")).isEmpty();
  }

  @Test
  void reportsExistingNonFolderDestinationAsConflict() {
    requestAdapter.whenRequest(
        HttpMethod.GET,
        "/drives/drive-1/items/approot-id%3A%2Ftaxes%3A",
        () -> folder("taxes-id", "taxes"));
    requestAdapter.whenRequest(
        HttpMethod.GET,
        "/drives/drive-1/items/approot-id%3A%2Ftaxes%2F2026%3A",
        () -> file("file-1", "2026"));

    assertThatThrownBy(() -> adapter.ensureFolder("bookie/taxes", "2026"))
        .isInstanceOfSatisfying(
            IntegrationException.class,
            failure -> {
              assertThat(failure.getKind()).isEqualTo(IntegrationFailureKind.CONFLICT);
              assertThat(failure.isManualReviewRequired()).isTrue();
            });
  }

  @Test
  void mapsRateLimitsToRetryableTypedFailures() {
    requestAdapter.whenError(HttpMethod.GET, "/drives/drive-1/items/file-1", 429);

    assertThatThrownBy(() -> adapter.getItem("file-1"))
        .isInstanceOfSatisfying(
            IntegrationException.class,
            failure -> {
              assertThat(failure.getKind()).isEqualTo(IntegrationFailureKind.RATE_LIMITED);
              assertThat(failure.isRetryable()).isTrue();
              assertThat(failure.isManualReviewRequired()).isFalse();
            });
  }

  @Test
  void rejectsTraversalBeforeCallingGraph() {
    assertThatThrownBy(() -> adapter.listChildren("../outside"))
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessageContaining("configured root");
  }

  @Test
  void recognizesPercentEncodedAppFolderPathsWithSpacesAndHandlesRootBookieFolderOperations() {
    DriveItem spaceRoot = folder("approot-id", "Bookie Outlook App");
    ItemReference spaceParent = new ItemReference();
    spaceParent.setPath("/drives/drive-1/root:/Apps");
    spaceRoot.setParentReference(spaceParent);
    requestAdapter.whenRequest(HttpMethod.GET, "/drives/drive-1/special/approot", () -> spaceRoot);

    OneDriveItem encodedChild =
        OneDriveItem.builder()
            .id("b-1")
            .name("b.bookiebak")
            .parentPath("/drives/drive-1/root:/Apps/Bookie%20Outlook%20App/backups")
            .build();
    OneDriveItem nestedReceiptsBackup =
        OneDriveItem.builder()
            .id("r-1")
            .name("x.sql")
            .parentPath("/drives/drive-1/root:/Apps/Bookie%20Outlook%20App/receipts/backups")
            .build();

    assertThat(adapter.isAppFolderItem(encodedChild)).isTrue();
    assertThat(adapter.appFolderRelativeParentPath(encodedChild)).contains("backups");
    assertThat(adapter.appFolderRelativeParentPath(nestedReceiptsBackup))
        .contains("receipts/backups");

    requestAdapter.whenRequest(
        HttpMethod.GET,
        "/drives/drive-1/items/approot-id/children",
        () -> response(folder("f-2026", "2026")));
    assertThat(adapter.listChildren("bookie/")).hasSize(1);

    requestAdapter.whenRequest(
        HttpMethod.GET,
        "/drives/drive-1/items/approot-id%3A%2F2026%3A",
        () -> folder("f-2026", "2026"));
    assertThat(adapter.ensureFolder("bookie//", "2026")).isEqualTo("f-2026");

    assertThatThrownBy(() -> adapter.upload("bookie/", new ByteArrayInputStream(new byte[] {1})))
        .isInstanceOf(IllegalArgumentException.class);
  }

  private static DriveItem file(String id, String name) {
    DriveItem item = new DriveItem();
    item.setId(id);
    item.setName(name);
    return item;
  }

  private static DriveItem folder(String id, String name) {
    DriveItem item = file(id, name);
    item.setFolder(new Folder());
    return item;
  }

  private static DriveItemCollectionResponse response(DriveItem... items) {
    DriveItemCollectionResponse response = new DriveItemCollectionResponse();
    response.setValue(List.of(items));
    return response;
  }

  private static final class RecordingRequestAdapter implements RequestAdapter {

    private final Map<String, Supplier<Object>> handlers = new LinkedHashMap<>();
    private final List<URI> uris = new ArrayList<>();
    private final SerializationWriterFactory writerFactory =
        mock(SerializationWriterFactory.class, org.mockito.Answers.RETURNS_DEEP_STUBS);

    private RecordingRequestAdapter() throws Exception {
      when(writerFactory.getSerializationWriter(any()))
          .thenReturn(
              mock(
                  com.microsoft.kiota.serialization.SerializationWriter.class,
                  org.mockito.Answers.RETURNS_DEEP_STUBS));
    }

    void whenRequest(HttpMethod method, String rawPathFragment, Supplier<Object> supplier) {
      handlers.put(method.name() + " " + rawPathFragment, supplier);
    }

    void whenError(HttpMethod method, String rawPathFragment, int statusCode) {
      handlers.put(
          method.name() + " " + rawPathFragment,
          () -> {
            ApiException ex = mock(ApiException.class);
            when(ex.getResponseStatusCode()).thenReturn(statusCode);
            throw ex;
          });
    }

    List<URI> recordedUris() {
      return List.copyOf(uris);
    }

    @Override
    public String getBaseUrl() {
      return "https://graph.microsoft.com/v1.0";
    }

    @Override
    public void setBaseUrl(String baseUrl) {}

    @Override
    public SerializationWriterFactory getSerializationWriterFactory() {
      return writerFactory;
    }

    @Override
    @SuppressWarnings("unchecked")
    public <ModelType extends Parsable> ModelType send(
        RequestInformation requestInfo,
        java.util.HashMap<String, ParsableFactory<? extends Parsable>> errorMappings,
        ParsableFactory<ModelType> factory) {
      try {
        requestInfo.pathParameters.putIfAbsent("baseurl", getBaseUrl());
        URI uri = requestInfo.getUri();
        uris.add(uri);
        String keyPrefix = requestInfo.httpMethod.name() + " ";
        for (var entry : handlers.entrySet()) {
          if (entry.getKey().startsWith(keyPrefix)
              && uri.toString().contains(entry.getKey().substring(keyPrefix.length()))) {
            return (ModelType) entry.getValue().get();
          }
        }
        throw new AssertionError("Unstubbed Graph request: " + requestInfo.httpMethod + " " + uri);
      } catch (ApiException e) {
        throw e;
      } catch (Exception e) {
        throw new RuntimeException(e);
      }
    }

    @Override
    public <ModelType> ModelType sendPrimitive(
        RequestInformation requestInfo,
        java.util.HashMap<String, ParsableFactory<? extends Parsable>> errorMappings,
        Class<ModelType> targetClass) {
      throw new UnsupportedOperationException();
    }

    @Override
    public <ModelType extends Parsable> List<ModelType> sendCollection(
        RequestInformation requestInfo,
        java.util.HashMap<String, ParsableFactory<? extends Parsable>> errorMappings,
        ParsableFactory<ModelType> factory) {
      throw new UnsupportedOperationException();
    }

    @Override
    public <ModelType> List<ModelType> sendPrimitiveCollection(
        RequestInformation requestInfo,
        java.util.HashMap<String, ParsableFactory<? extends Parsable>> errorMappings,
        Class<ModelType> targetClass) {
      throw new UnsupportedOperationException();
    }

    @Override
    public <ModelType extends Enum<ModelType>> ModelType sendEnum(
        RequestInformation requestInfo,
        java.util.HashMap<String, ParsableFactory<? extends Parsable>> errorMappings,
        com.microsoft.kiota.serialization.ValuedEnumParser<ModelType> enumParser) {
      throw new UnsupportedOperationException();
    }

    @Override
    public <ModelType extends Enum<ModelType>> List<ModelType> sendEnumCollection(
        RequestInformation requestInfo,
        java.util.HashMap<String, ParsableFactory<? extends Parsable>> errorMappings,
        com.microsoft.kiota.serialization.ValuedEnumParser<ModelType> enumParser) {
      throw new UnsupportedOperationException();
    }

    @Override
    public void enableBackingStore(
        com.microsoft.kiota.store.BackingStoreFactory backingStoreFactory) {}

    @Override
    public <T> T convertToNativeRequest(RequestInformation requestInfo) {
      throw new UnsupportedOperationException();
    }
  }
}
