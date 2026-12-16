export async function prepareSignaturePhoto(file: File): Promise<HTMLCanvasElement> {
  if (!['image/png', 'image/jpeg'].includes(file.type) || file.size > 2 * 1024 * 1024) {
    throw new Error('Choose a PNG or JPEG image up to 2 MB.');
  }
  const bitmap = await createImageBitmap(file).catch(() => {
    throw new Error('This image could not be opened. Choose another PNG or JPEG.');
  });
  try {
    const longestSide = Math.max(bitmap.width, bitmap.height);
    if (longestSide > 4096) throw new Error('Choose an image no larger than 4096 pixels per side.');
    const ratio = Math.min(1, 1200 / longestSide);
    const photo = document.createElement('canvas');
    photo.width = Math.max(1, Math.round(bitmap.width * ratio));
    photo.height = Math.max(1, Math.round(bitmap.height * ratio));
    const context = photo.getContext('2d')!;
    context.drawImage(bitmap, 0, 0, photo.width, photo.height);
    const image = context.getImageData(0, 0, photo.width, photo.height);
    removePaper(image);
    context.putImageData(image, 0, 0);
    const cropped = cropSignatureInk(photo);
    if (!cropped) throw new Error('No visible signature found. Choose an image with dark ink on plain light paper.');
    return cropped;
  } finally {
    bitmap.close();
  }
}

function removePaper({ data, width, height }: ImageData) {
  const left = 0, right = width - 1, top = 0, bottom = height - 1;
  const middleX = Math.floor(right / 2), middleY = Math.floor(bottom / 2);
  const border = [[left, top], [right, top], [left, bottom], [right, bottom],
    [middleX, top], [middleX, bottom], [left, middleY], [right, middleY]]
    .map(([x, y]) => (y * width + x) * 4);
  if (border.filter(index => data[index + 3] < 240).length >= 2) return;

  // Estimate the colour of plain paper from the edges, not the ink in the centre.
  const paper = [0, 1, 2].map(channel => border.map(index => data[index + channel]).sort((a, b) => a - b)[4]);
  const matchingEdges = border.filter(index => paper.every((color, channel) =>
    Math.abs(color - data[index + channel]) <= 36));
  if (Math.min(...paper) < 150 || matchingEdges.length < 5) {
    throw new Error('Use a photo of dark ink on plain light paper, or a transparent PNG.');
  }

  for (let index = 0; index < data.length; index += 4) {
    const contrast = Math.max(paper[0] - data[index], paper[1] - data[index + 1], paper[2] - data[index + 2]);
    const coverage = Math.max(0, Math.min(1, (contrast - 32) / 63));
    data[index + 3] *= coverage;
    if (coverage > 0 && coverage < 1) {
      // Undo the paper colour in partly transparent edge pixels to avoid a pale halo.
      for (let channel = 0; channel < 3; channel++) {
        data[index + channel] = paper[channel] + (data[index + channel] - paper[channel]) / coverage;
      }
    }
  }
}

export function cropSignatureInk(pad: HTMLCanvasElement) {
  const context = pad.getContext('2d');
  if (!context) return undefined;
  const { width, height } = pad;
  const pixels = context.getImageData(0, 0, width, height).data;
  let left = width, top = height, right = -1, bottom = -1;
  for (let y = 0; y < height; y++) {
    for (let x = 0; x < width; x++) {
      if (pixels[(y * width + x) * 4 + 3] === 0) continue;
      left = Math.min(left, x);
      right = Math.max(right, x);
      top = Math.min(top, y);
      bottom = Math.max(bottom, y);
    }
  }
  if (right < left) return undefined;
  const cropped = document.createElement('canvas');
  cropped.width = right - left + 1;
  cropped.height = bottom - top + 1;
  cropped.getContext('2d')?.drawImage(pad, left, top, cropped.width, cropped.height, 0, 0, cropped.width, cropped.height);
  return cropped;
}
