package jp.example.attendance.qrprint;

import jakarta.servlet.http.HttpServletRequest;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.util.Arrays;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;
import javax.imageio.ImageIO;
import javax.imageio.stream.MemoryCacheImageInputStream;
import jp.example.attendance.identity.AdministratorAccess;
import jp.example.attendance.identity.IdentityProvider.Identity;
import jp.example.attendance.web.ApiProblems;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.ErrorResponseException;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/admin/qr-print-backgrounds")
class QrPrintBackgroundController {
  private static final byte[] PNG_END = {
    0, 0, 0, 0, 'I', 'E', 'N', 'D', (byte) 0xae, 0x42, 0x60, (byte) 0x82
  };
  private final AdministratorAccess administrators;
  private final QrPrintRepository repository;
  private final TransactionTemplate uploads;

  QrPrintBackgroundController(
      AdministratorAccess administrators,
      QrPrintRepository repository,
      PlatformTransactionManager transactionManager) {
    this.administrators = administrators;
    this.repository = repository;
    this.uploads = new TransactionTemplate(transactionManager);
    this.uploads.setIsolationLevel(TransactionDefinition.ISOLATION_READ_COMMITTED);
  }

  @GetMapping
  List<QrPrintRepository.Background> list(@AuthenticationPrincipal Identity actor) {
    requireAdministrator(actor);
    return repository.backgrounds();
  }

  @GetMapping("/{id}")
  ResponseEntity<byte[]> image(
      @AuthenticationPrincipal Identity actor, @PathVariable("id") UUID id) {
    requireAdministrator(actor);
    var image =
        repository
            .image(id)
            .orElseThrow(() -> problem(HttpStatus.NOT_FOUND, "qr_background_not_found"));
    return ResponseEntity.ok()
        .cacheControl(CacheControl.noStore())
        .contentType(MediaType.parseMediaType(image.contentType()))
        .body(image.bytes());
  }

  @PostMapping(consumes = {MediaType.IMAGE_PNG_VALUE, MediaType.IMAGE_JPEG_VALUE})
  ResponseEntity<QrPrintRepository.Background> create(
      @AuthenticationPrincipal Identity actor,
      @RequestParam("name") String name,
      HttpServletRequest request)
      throws IOException {
    requireAdministrator(actor);
    String title = name.strip();
    if (title.isEmpty()
        || title.codePointCount(0, title.length()) > 200
        || title.codePoints().anyMatch(Character::isISOControl)) throw invalid();
    int maxBytes = QrPrintDesign.LIMITS.maxBackgroundBytes();
    byte[] bytes = request.getInputStream().readNBytes(maxBytes + 1);
    if (bytes.length > maxBytes) throw problem(HttpStatus.valueOf(413), "qr_background_too_large");
    String format = MediaType.parseMediaType(request.getContentType()).getSubtype();
    var background = inspect(title, format, bytes);
    // Receive and decode before borrowing a connection for the authorized write.
    uploads.executeWithoutResult(
        transaction -> {
          administrators.lockAssignmentsForRead();
          requireAdministrator(actor);
          repository.addBackground(background, "image/" + format, bytes, actor.employeeId());
        });
    return ResponseEntity.status(HttpStatus.CREATED).body(background);
  }

  @DeleteMapping("/{id}")
  @Transactional(isolation = Isolation.READ_COMMITTED)
  ResponseEntity<?> delete(@AuthenticationPrincipal Identity actor, @PathVariable("id") UUID id) {
    administrators.lockAssignmentsForRead();
    requireAdministrator(actor);
    if (!repository.lockBackground(id, true))
      throw problem(HttpStatus.NOT_FOUND, "qr_background_not_found");

    // Read references after taking the lock shared by design saves, including hidden designs.
    var usages = repository.backgroundUsages(id);
    if (!usages.isEmpty()) {
      var problem =
          ApiProblems.create(
              HttpStatus.CONFLICT, "qr_background_in_use", "The image is used by saved designs.");
      problem.setProperty("usages", usages);
      return ResponseEntity.status(HttpStatus.CONFLICT)
          .contentType(MediaType.APPLICATION_PROBLEM_JSON)
          .body(problem);
    }
    repository.deleteBackground(id);
    return ResponseEntity.noContent().build();
  }

  private static QrPrintRepository.Background inspect(String name, String format, byte[] bytes) {
    if ("png".equals(format)
        && (bytes.length < PNG_END.length
            || !Arrays.equals(
                bytes, bytes.length - PNG_END.length, bytes.length, PNG_END, 0, PNG_END.length)))
      throw invalid();
    try (var input = new MemoryCacheImageInputStream(new ByteArrayInputStream(bytes))) {
      var readers = ImageIO.getImageReaders(input);
      if (!readers.hasNext()) throw invalid();
      var reader = readers.next();
      try {
        if (!format.equalsIgnoreCase(reader.getFormatName())) throw invalid();
        reader.setInput(input, true, true);
        int width = reader.getWidth(0);
        int height = reader.getHeight(0);
        if (width < 1
            || height < 1
            || width > QrPrintDesign.LIMITS.maxSide()
            || height > QrPrintDesign.LIMITS.maxSide()
            || (long) width * height > QrPrintDesign.LIMITS.maxArea()) throw invalid();
        // Both decoders may recover from truncated data. Reject recovery warnings.
        var warned = new AtomicBoolean();
        reader.addIIOReadWarningListener((source, warning) -> warned.set(true));
        var decoded = reader.read(0);
        if (decoded == null || warned.get()) throw invalid();
        return new QrPrintRepository.Background(UUID.randomUUID(), name, width, height);
      } finally {
        reader.dispose();
      }
    } catch (IOException | IllegalArgumentException | IndexOutOfBoundsException error) {
      throw invalid();
    }
  }

  private void requireAdministrator(Identity actor) {
    if (!administrators.allows(actor.employeeId()))
      throw problem(HttpStatus.FORBIDDEN, "access_denied");
  }

  private static ErrorResponseException invalid() {
    return problem(HttpStatus.BAD_REQUEST, "invalid_qr_background");
  }

  private static ErrorResponseException problem(HttpStatus status, String code) {
    return new ErrorResponseException(
        status,
        ApiProblems.create(status, code, "The QR background request could not be completed."),
        null);
  }
}
