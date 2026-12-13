package jp.example.attendance.qrprint;

import java.util.UUID;
import tools.jackson.databind.JsonNode;

record QrPrintDesign(
    int width,
    int height,
    String headline,
    String guidance,
    int qrX,
    int qrY,
    int qrPercent,
    UUID backgroundId,
    int backgroundZoom,
    int backgroundX,
    int backgroundY) {
  static final Limits LIMITS =
      new Limits(300, 5000, 16000000, 60, 120, 30, 60, 280, 20, 5 * 1024 * 1024);
  static final QrPrintDesign DEFAULT =
      new QrPrintDesign(2480, 3508, "", "", 28, 34, 45, null, 100, 50, 50);

  static QrPrintDesign parse(JsonNode node) {
    if (node == null || !node.isObject()) throw new IllegalArgumentException();
    var design =
        new QrPrintDesign(
            integer(node, "width"),
            integer(node, "height"),
            text(node, "headline"),
            text(node, "guidance"),
            integer(node, "qrX"),
            integer(node, "qrY"),
            integer(node, "qrPercent"),
            backgroundId(node),
            optionalInteger(node, "backgroundZoom", 100),
            optionalInteger(node, "backgroundX", 50),
            optionalInteger(node, "backgroundY", 50));
    if (!design.valid()) throw new IllegalArgumentException();
    return design;
  }

  private static UUID backgroundId(JsonNode node) {
    var value = node.path("backgroundId");
    if (value.isMissingNode() || value.isNull()) return null;
    String text = text(node, "backgroundId");
    var id = UUID.fromString(text);
    if (!id.toString().equalsIgnoreCase(text)) throw new IllegalArgumentException();
    return id;
  }

  private static int optionalInteger(JsonNode node, String name, int fallback) {
    return node.path(name).isMissingNode() ? fallback : integer(node, name);
  }

  private boolean valid() {
    var limits = LIMITS;
    if (width < limits.minSide()
        || width > limits.maxSide()
        || height < limits.minSide()
        || height > limits.maxSide()
        || width * height > limits.maxArea()
        || !validText(headline, limits.headlineLength(), false)
        || !validText(guidance, limits.guidanceLength(), true)
        || qrX < 0
        || qrX > 100
        || qrY < 0
        || qrY > 100
        || qrPercent < limits.minQrPercent()
        || qrPercent > limits.maxQrPercent()
        || backgroundZoom < 100
        || backgroundZoom > 300
        || backgroundX < 0
        || backgroundX > 100
        || backgroundY < 0
        || backgroundY > 100) return false;
    int left = width * qrX / 100;
    int top = height * qrY / 100;
    int size = Math.min(width, height) * qrPercent / 100;
    return size >= limits.minQrPixels()
        && left + size <= width
        && top >= height * limits.textZonePercent() / 100
        && top + size <= height * (100 - limits.textZonePercent()) / 100;
  }

  private static boolean validText(String text, int max, boolean multiline) {
    return text.codePointCount(0, text.length()) <= max
        && text.codePoints()
            .noneMatch(point -> Character.isISOControl(point) && !(multiline && point == '\n'));
  }

  private static int integer(JsonNode node, String field) {
    var value = node.path(field);
    if (!value.isInt()) throw new IllegalArgumentException();
    return value.intValue();
  }

  private static String text(JsonNode node, String field) {
    var value = node.path(field);
    if (!value.isString()) throw new IllegalArgumentException();
    return value.stringValue();
  }

  record Limits(
      int minSide,
      int maxSide,
      int maxArea,
      int headlineLength,
      int guidanceLength,
      int minQrPercent,
      int maxQrPercent,
      int minQrPixels,
      int textZonePercent,
      int maxBackgroundBytes) {}
}
