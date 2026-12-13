export type QrGrid = { size: number; cells: string };

export type QrPrintDesign = {
  width: number;
  height: number;
  headline: string;
  guidance: string;
  qrX: number;
  qrY: number;
  qrPercent: number;
  backgroundId: string | null;
  backgroundZoom: number;
  backgroundX: number;
  backgroundY: number;
};

export type PrintLimits = {
  minSide: number;
  maxSide: number;
  maxArea: number;
  headlineLength: number;
  guidanceLength: number;
  minQrPercent: number;
  maxQrPercent: number;
  minQrPixels: number;
  textZonePercent: number;
  maxBackgroundBytes: number;
};

export const paperSizes = [
  { label: "A4 縦", width: 2480, height: 3508 },
  { label: "A4 横", width: 3508, height: 2480 },
  { label: "B5 縦", width: 2150, height: 3035 },
  { label: "B5 横", width: 3035, height: 2150 },
];

function geometry(design: QrPrintDesign, limits: PrintLimits) {
  return {
    left: Math.floor((design.width * design.qrX) / 100),
    top: Math.floor((design.height * design.qrY) / 100),
    size: Math.floor(
      (Math.min(design.width, design.height) * design.qrPercent) / 100,
    ),
    headerEnd: Math.floor((design.height * limits.textZonePercent) / 100),
    footerStart: Math.floor(
      (design.height * (100 - limits.textZonePercent)) / 100,
    ),
  };
}

export function centered(design: QrPrintDesign): QrPrintDesign {
  const size = (Math.min(design.width, design.height) * design.qrPercent) / 100;
  return {
    ...design,
    qrX: Math.round(50 - (size * 50) / design.width),
    qrY: Math.round(50 - (size * 50) / design.height),
  };
}

export function validateDesign(design: QrPrintDesign, limits: PrintLimits) {
  if (
    ![design.backgroundX, design.backgroundY].every(
      (n) => Number.isInteger(n) && n >= 0 && n <= 100,
    ) ||
    !Number.isInteger(design.backgroundZoom) ||
    design.backgroundZoom < 100 ||
    design.backgroundZoom > 300
  )
    return "背景の拡大率は100〜300%、切り取り位置は0〜100%にしてください。";
  const dimensionsValid = [design.width, design.height].every(
    (n) => Number.isInteger(n) && n >= limits.minSide && n <= limits.maxSide,
  );
  if (!dimensionsValid || design.width * design.height > limits.maxArea)
    return `幅と高さは各${limits.minSide}〜${limits.maxSide}px、面積は${(limits.maxArea / 10000).toLocaleString("ja-JP")}万画素以下にしてください。`;
  if (
    [...design.headline].length > limits.headlineLength ||
    [...design.guidance].length > limits.guidanceLength ||
    /[\u0000-\u001f\u007f-\u009f]/u.test(design.headline) ||
    /[\u0000-\u0009\u000b-\u001f\u007f-\u009f]/u.test(design.guidance)
  )
    return `見出しは${limits.headlineLength}文字、案内文は${limits.guidanceLength}文字までです。制御文字は使えません。`;
  const positionsValid = [design.qrX, design.qrY].every(
    (n) => Number.isInteger(n) && n >= 0 && n <= 100,
  );
  const qr = geometry(design, limits);
  if (
    !positionsValid ||
    !Number.isInteger(design.qrPercent) ||
    design.qrPercent < limits.minQrPercent ||
    design.qrPercent > limits.maxQrPercent ||
    qr.size < limits.minQrPixels
  )
    return `位置は0〜100%、大きさは用紙の短辺の${limits.minQrPercent}〜${limits.maxQrPercent}%、かつ${limits.minQrPixels}px以上にしてください。`;
  if (
    qr.left + qr.size > design.width ||
    qr.top < qr.headerEnd ||
    qr.top + qr.size > qr.footerStart
  )
    return "QRが用紙の左右からはみ出さず、見出しと案内文の間に入るように調整してください。";
}

function drawText(
  ctx: CanvasRenderingContext2D,
  text: string,
  width: number,
  top: number,
  height: number,
  weight: number,
) {
  if (!text.trim()) return;
  const lineWidth = width * 0.84;
  const startingSize = Math.max(
    1,
    Math.floor(Math.min(width * 0.07, height * 0.43)),
  );
  for (let size = startingSize; size >= 1; size--) {
    ctx.font = `${weight} ${size}px sans-serif`;
    const rows = text.split("\n").flatMap((paragraph) => {
      const lines = [];
      let line = "";
      for (const character of paragraph) {
        if (line && ctx.measureText(line + character).width > lineWidth) {
          lines.push(line);
          line = "";
        }
        line += character;
      }
      return [...lines, line];
    });
    const lineHeight = Math.ceil(size * 1.3);
    if (rows.length * lineHeight > height * 0.82 && size > 1) continue;
    const start = top + (height - (rows.length - 1) * lineHeight) / 2;
    ctx.fillStyle = "#171717";
    ctx.textAlign = "center";
    ctx.textBaseline = "middle";
    rows.forEach((row, index) =>
      ctx.fillText(row, width / 2, start + index * lineHeight, lineWidth),
    );
    return;
  }
}

export function drawPoster(
  canvas: HTMLCanvasElement,
  design: QrPrintDesign,
  limits: PrintLimits,
  grid?: QrGrid,
  background?: ImageBitmap,
) {
  canvas.width = design.width;
  canvas.height = design.height;
  const ctx = canvas.getContext("2d", { alpha: false });
  if (!ctx) throw new Error("Canvas unavailable");
  ctx.fillStyle = "#ffffff";
  ctx.fillRect(0, 0, design.width, design.height);
  const { left, top, size, headerEnd, footerStart } = geometry(design, limits);
  if (background) {
    const scale =
      (Math.max(
        design.width / background.width,
        design.height / background.height,
      ) *
        design.backgroundZoom) /
      100;
    const width = background.width * scale;
    const height = background.height * scale;
    ctx.drawImage(
      background,
      ((design.width - width) * design.backgroundX) / 100,
      ((design.height - height) * design.backgroundY) / 100,
      width,
      height,
    );
    ctx.fillStyle = "rgba(255,255,255,0.92)";
    if (design.headline.trim()) ctx.fillRect(0, 0, design.width, headerEnd);
    if (design.guidance.trim())
      ctx.fillRect(0, footerStart, design.width, design.height - footerStart);
  }
  drawText(ctx, design.headline, design.width, 0, headerEnd, 700);
  drawText(
    ctx,
    design.guidance,
    design.width,
    footerStart,
    design.height - footerStart,
    400,
  );

  if (!grid) {
    ctx.fillStyle = "#f2f3f5";
    ctx.fillRect(left, top, size, size);
    ctx.save();
    ctx.translate(left, top);
    drawText(ctx, "QR未発行", size, 0, size, 400);
    ctx.restore();
    return;
  }
  const quiet = 4;
  const span = grid.size + quiet * 2;
  const module = Math.floor(size / span);
  if (module < 4) throw new Error("QR modules too small for print");
  const pad = Math.floor((size - span * module) / 2) + quiet * module;
  ctx.fillStyle = "#ffffff";
  ctx.fillRect(left, top, size, size);
  ctx.fillStyle = "#000000";
  for (let row = 0; row < grid.size; row++) {
    for (let col = 0; col < grid.size; col++) {
      if (grid.cells[row * grid.size + col] === "1")
        ctx.fillRect(
          left + pad + col * module,
          top + pad + row * module,
          module,
          module,
        );
    }
  }
}
