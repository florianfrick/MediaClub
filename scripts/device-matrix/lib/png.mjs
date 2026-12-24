import zlib from "node:zlib";

/**
 * Minimal dependency-free PNG reader for opaque Android screenshots.
 *
 * Supports 8-bit RGB/RGBA/grayscale/indexed, non-interlaced PNGs written by
 * Android Bitmap.compress(PNG). Returns automation statistics plus a 32x32
 * grayscale fingerprint used to measure changes against a previous run.
 */
export function analyzePng(buffer) {
  const decoded = decodePng(buffer);
  const { width, height, data, channels, palette } = decoded;
  const stride = channels * width;

  const sampleStep = Math.max(1, Math.floor(Math.sqrt((width * height) / 500000)));
  const seen = new Uint8Array(4096);
  const bucketCounts = new Uint32Array(4096);
  const fpSize = 32;
  const fpSum = new Float64Array(fpSize * fpSize);
  const fpCount = new Uint32Array(fpSize * fpSize);

  let samples = 0;
  let sum = 0;
  let sumSq = 0;
  let dark = 0;
  let bright = 0;
  let bucketCount = 0;

  for (let y = 0; y < height; y += sampleStep) {
    for (let x = 0; x < width; x += sampleStep) {
      const offset = y * stride + x * channels;
      let r;
      let g;
      let b;
      if (palette) {
        const index = data[offset];
        r = palette[index * 3] ?? 0;
        g = palette[index * 3 + 1] ?? 0;
        b = palette[index * 3 + 2] ?? 0;
      } else if (channels >= 3) {
        r = data[offset];
        g = data[offset + 1];
        b = data[offset + 2];
      } else {
        r = data[offset];
        g = r;
        b = r;
      }
      const luma = (r * 299 + g * 587 + b * 114) / 1000;
      sum += luma;
      sumSq += luma * luma;
      if (luma < 8) dark += 1;
      if (luma > 247) bright += 1;

      const bucket = ((r >> 4) << 8) | ((g >> 4) << 4) | (b >> 4);
      if (seen[bucket] === 0) {
        seen[bucket] = 1;
        bucketCount += 1;
      }
      bucketCounts[bucket] += 1;

      const fx = Math.min(fpSize - 1, Math.floor((x * fpSize) / width));
      const fy = Math.min(fpSize - 1, Math.floor((y * fpSize) / height));
      const fpIndex = fy * fpSize + fx;
      fpSum[fpIndex] += luma;
      fpCount[fpIndex] += 1;
      samples += 1;
    }
  }

  const mean = samples ? sum / samples : 0;
  const variance = samples ? Math.max(0, sumSq / samples - mean * mean) : 0;
  let maxBucket = 0;
  for (let i = 0; i < bucketCounts.length; i += 1) {
    if (bucketCounts[i] > maxBucket) maxBucket = bucketCounts[i];
  }
  const dominantShare = samples ? maxBucket / samples : 0;
  const stdDev = Math.sqrt(variance);
  const darkShare = samples ? dark / samples : 0;
  const brightShare = samples ? bright / samples : 0;

  const fingerprint = Buffer.alloc(fpSize * fpSize);
  for (let i = 0; i < fingerprint.length; i += 1) {
    fingerprint[i] = fpCount[i] ? Math.round(fpSum[i] / fpCount[i]) : 0;
  }

  const flags = [];
  const details = {
    bucketCount,
    dominantShare: round(dominantShare, 4),
    meanLuma: round(mean, 2),
    stdDevLuma: round(stdDev, 2),
    darkShare: round(darkShare, 4),
    brightShare: round(brightShare, 4),
  };
  if (bucketCount <= 4 || (dominantShare >= 0.995 && stdDev < 6)) {
    flags.push("blank_or_near_uniform");
  }
  if (darkShare >= 0.97) flags.push("very_dark");
  if (brightShare >= 0.97) flags.push("very_bright");
  if (width < 240 || height < 240) flags.push("too_small");

  return {
    width,
    height,
    flags,
    details,
    fingerprint: fingerprint.toString("base64"),
  };
}

export function fingerprintDistance(aBase64, bBase64) {
  if (!aBase64 || !bBase64) return null;
  const a = Buffer.from(aBase64, "base64");
  const b = Buffer.from(bBase64, "base64");
  if (a.length !== b.length || a.length === 0) return null;
  let diff = 0;
  for (let i = 0; i < a.length; i += 1) {
    diff += Math.abs(a[i] - b[i]);
  }
  return round(diff / a.length, 3);
}

function decodePng(buffer) {
  const signature = Buffer.from([0x89, 0x50, 0x4e, 0x47, 0x0d, 0x0a, 0x1a, 0x0a]);
  if (buffer.length < 8 || !buffer.subarray(0, 8).equals(signature)) {
    throw new Error("Not a PNG file");
  }
  let offset = 8;
  let width = 0;
  let height = 0;
  let bitDepth = 0;
  let colorType = 0;
  let interlace = 0;
  let palette = null;
  const idat = [];
  while (offset + 8 <= buffer.length) {
    const length = buffer.readUInt32BE(offset);
    const type = buffer.toString("ascii", offset + 4, offset + 8);
    const dataStart = offset + 8;
    const dataEnd = dataStart + length;
    if (dataEnd + 4 > buffer.length) throw new Error("Truncated PNG chunk");
    if (type === "IHDR") {
      width = buffer.readUInt32BE(dataStart);
      height = buffer.readUInt32BE(dataStart + 4);
      bitDepth = buffer[dataStart + 8];
      colorType = buffer[dataStart + 9];
      interlace = buffer[dataStart + 12];
    } else if (type === "PLTE") {
      palette = buffer.subarray(dataStart, dataEnd);
    } else if (type === "IDAT") {
      idat.push(buffer.subarray(dataStart, dataEnd));
    } else if (type === "IEND") {
      break;
    }
    offset = dataEnd + 4;
  }
  if (!width || !height) throw new Error("PNG missing IHDR");
  if (bitDepth !== 8) throw new Error(`Unsupported PNG bit depth: ${bitDepth}`);
  if (interlace !== 0) throw new Error("Interlaced PNG is not supported");

  let channels;
  if (colorType === 0) channels = 1;
  else if (colorType === 2) channels = 3;
  else if (colorType === 3) channels = 1;
  else if (colorType === 4) channels = 2;
  else if (colorType === 6) channels = 4;
  else throw new Error(`Unsupported PNG color type: ${colorType}`);

  const inflated = zlib.inflateSync(Buffer.concat(idat));
  const stride = width * channels;
  if (inflated.length < height * (stride + 1)) {
    throw new Error("PNG image data is shorter than expected");
  }
  const data = Buffer.allocUnsafe(stride * height);
  for (let y = 0; y < height; y += 1) {
    const rowStart = y * (stride + 1);
    const filter = inflated[rowStart];
    const src = rowStart + 1;
    const dst = y * stride;
    for (let x = 0; x < stride; x += 1) {
      const raw = inflated[src + x];
      const left = x >= channels ? data[dst + x - channels] : 0;
      const up = y > 0 ? data[dst - stride + x] : 0;
      const upLeft = x >= channels && y > 0 ? data[dst - stride + x - channels] : 0;
      let value;
      if (filter === 0) value = raw;
      else if (filter === 1) value = (raw + left) & 0xff;
      else if (filter === 2) value = (raw + up) & 0xff;
      else if (filter === 3) value = (raw + ((left + up) >> 1)) & 0xff;
      else if (filter === 4) value = (raw + paeth(left, up, upLeft)) & 0xff;
      else throw new Error(`Unsupported PNG filter: ${filter}`);
      data[dst + x] = value;
    }
  }
  return { width, height, data, channels, palette };
}

function paeth(a, b, c) {
  const p = a + b - c;
  const pa = Math.abs(p - a);
  const pb = Math.abs(p - b);
  const pc = Math.abs(p - c);
  if (pa <= pb && pa <= pc) return a;
  if (pb <= pc) return b;
  return c;
}

function round(value, digits) {
  const factor = 10 ** digits;
  return Math.round(value * factor) / factor;
}
