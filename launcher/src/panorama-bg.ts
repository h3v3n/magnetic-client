import * as THREE from "three";
import { invoke } from "@tauri-apps/api/core";

const BUNDLED_FACES = [
  "/panorama/panorama_0.png",
  "/panorama/panorama_1.png",
  "/panorama/panorama_2.png",
  "/panorama/panorama_3.png",
  "/panorama/panorama_4.png",
  "/panorama/panorama_5.png",
];

function loadImage(src: string): Promise<HTMLImageElement> {
  return new Promise((resolve, reject) => {
    const img = new Image();
    img.decoding = "async";
    img.onload = () => resolve(img);
    img.onerror = () => reject(new Error(`Failed to load panorama image: ${src}`));
    img.src = src;
  });
}

function rotateImage180(img: HTMLImageElement): HTMLCanvasElement {
  const c = document.createElement("canvas");
  c.width = img.naturalWidth || img.width;
  c.height = img.naturalHeight || img.height;
  const ctx = c.getContext("2d")!;
  ctx.translate(c.width, c.height);
  ctx.rotate(Math.PI);
  ctx.drawImage(img, 0, 0);
  return c;
}

export class PanoramaBackgroundController {
  private canvas: HTMLCanvasElement;
  private renderer: THREE.WebGLRenderer | null = null;
  private scene = new THREE.Scene();
  private camera: THREE.PerspectiveCamera;
  private cubeTexture: THREE.CubeTexture | null = null;

  private rafId = 0;
  private lastFrameMs = performance.now();
  private lastDrawMs = 0;
  private elapsedSec = 0;
  private yawRad = 0;
  private ready = false;
  private gameRunning = false;
  private focused = document.hasFocus();

  constructor(canvas: HTMLCanvasElement) {
    this.canvas = canvas;
    const w = Math.max(1, window.innerWidth);
    const h = Math.max(1, window.innerHeight);
    this.camera = new THREE.PerspectiveCamera(85, w / h, 0.05, 10);
    this.camera.rotation.order = "YXZ";

    try {
      this.renderer = new THREE.WebGLRenderer({
        canvas: this.canvas,
        alpha: false,
        antialias: false,
        depth: false,
        stencil: false,
        powerPreference: "low-power",
      });
      this.renderer.setPixelRatio(Math.min(window.devicePixelRatio || 1, 1.0));
      this.renderer.setSize(w, h, false);
    } catch (err) {
      console.warn("[Panorama] WebGL unavailable, keeping CSS background:", err);
      return;
    }

    window.addEventListener("resize", this.onResize, { passive: true });
    document.addEventListener("visibilitychange", this.onVisibilityOrFocusChange);
    window.addEventListener("focus", this.onFocus);
    window.addEventListener("blur", this.onBlur);

    void this.loadPanoramaTextures();
  }

  public setGameRunning(running: boolean): void {
    if (this.gameRunning === running) return;
    this.gameRunning = running;
    this.updateLoopState();
  }

  private onFocus = (): void => {
    this.focused = true;
  };

  private onBlur = (): void => {
    this.focused = false;
  };

  private onVisibilityOrFocusChange = (): void => {
    this.updateLoopState();
  };

  private onResize = (): void => {
    if (!this.renderer) return;
    const w = Math.max(1, window.innerWidth);
    const h = Math.max(1, window.innerHeight);
    this.camera.aspect = w / h;
    this.camera.updateProjectionMatrix();
    this.renderer.setSize(w, h, false);
    if (this.ready && !this.isPaused()) {
      this.renderer.render(this.scene, this.camera);
    }
  };

  private isPaused(): boolean {
    return !this.ready || !this.renderer || document.hidden || this.gameRunning;
  }

  private async loadPanoramaTextures(): Promise<void> {
    let imgs: HTMLImageElement[] | null = null;

    try {
      imgs = await Promise.all(BUNDLED_FACES.map(loadImage));
    } catch {
      try {
        const fallbackDataUrls = await invoke<string[]>("get_panorama_faces");
        if (fallbackDataUrls.length === 6) {
          imgs = await Promise.all(fallbackDataUrls.map(loadImage));
        }
      } catch (err) {
        console.warn("[Panorama] Resource/jar texture fallback failed:", err);
      }
    }

    if (!imgs || imgs.length !== 6 || !this.renderer) return;

    // Three.js scene.background CubeTexture uses tFlip=-1:
    // [px (+X)=3 left, nx (-X)=1 right, py (+Y)=4 top (180°), ny (-Y)=5 bottom (180°), pz (+Z)=2 back, nz (-Z)=0 front]
    const py = rotateImage180(imgs[4]);
    const ny = rotateImage180(imgs[5]);
    const tex = new THREE.CubeTexture([imgs[3], imgs[1], py, ny, imgs[2], imgs[0]]);
    tex.flipY = false;
    tex.wrapS = THREE.ClampToEdgeWrapping;
    tex.wrapT = THREE.ClampToEdgeWrapping;
    tex.minFilter = THREE.LinearFilter;
    tex.magFilter = THREE.LinearFilter;
    tex.generateMipmaps = false;
    tex.colorSpace = THREE.SRGBColorSpace;
    tex.needsUpdate = true;

    this.cubeTexture = tex;
    this.scene.background = tex;
    this.ready = true;
    this.canvas.classList.add("is-ready");
    this.renderer.render(this.scene, this.camera);
    this.updateLoopState();
  }

  private updateLoopState(): void {
    if (this.isPaused()) {
      if (this.rafId !== 0) {
        cancelAnimationFrame(this.rafId);
        this.rafId = 0;
      }
      return;
    }

    if (this.rafId === 0) {
      this.lastFrameMs = performance.now();
      this.rafId = requestAnimationFrame(this.tick);
    }
  }

  private tick = (now: number): void => {
    if (this.isPaused()) {
      this.rafId = 0;
      return;
    }

    // Unfocused desktop window: throttle gently to ~15 FPS so CPU/GPU stays idle
    if (!this.focused && now - this.lastDrawMs < 66) {
      this.rafId = requestAnimationFrame(this.tick);
      return;
    }

    const dt = Math.min(0.05, Math.max(0.0001, (now - this.lastFrameMs) / 1000));
    this.lastFrameMs = now;
    this.lastDrawMs = now;

    this.elapsedSec += dt;
    // Matches Minecraft's smooth horizontal panorama spin (~2.0 deg/s) + gentle pitch sine wave
    this.yawRad = (this.yawRad - dt * 0.035) % (Math.PI * 2);
    const pitchRad = Math.sin(this.elapsedSec * 0.12) * 0.08;

    this.camera.rotation.y = this.yawRad;
    this.camera.rotation.x = pitchRad;
    this.renderer!.render(this.scene, this.camera);

    this.rafId = requestAnimationFrame(this.tick);
  };

  public dispose(): void {
    if (this.rafId !== 0) {
      cancelAnimationFrame(this.rafId);
      this.rafId = 0;
    }
    window.removeEventListener("resize", this.onResize);
    document.removeEventListener("visibilitychange", this.onVisibilityOrFocusChange);
    window.removeEventListener("focus", this.onFocus);
    window.removeEventListener("blur", this.onBlur);
    this.cubeTexture?.dispose();
    this.renderer?.dispose();
  }
}
