import { invoke } from "@tauri-apps/api/core";
import { IdleAnimation, SkinViewer, WalkingAnimation } from "skinview3d";
import * as THREE from "three";
import { CosmeticaCatalogItem, CosmeticaItemAssets, CustomCapeInfo, SelectedCosmetics } from "./types";

function createClassicSteveSkinCanvas(): HTMLCanvasElement {
  const canvas = document.createElement("canvas");
  canvas.width = 64;
  canvas.height = 64;
  const ctx = canvas.getContext("2d")!;
  ctx.clearRect(0, 0, 64, 64);

  // Classic Steve Head (8x8x8 at 0,0..32,16)
  ctx.fillStyle = "#c6967a";
  ctx.fillRect(0, 0, 32, 16);
  // Hair (top, back, sides, bangs)
  ctx.fillStyle = "#3b2716";
  ctx.fillRect(8, 0, 8, 8);
  ctx.fillRect(24, 8, 8, 8);
  ctx.fillRect(0, 8, 8, 4);
  ctx.fillRect(16, 8, 8, 4);
  ctx.fillRect(8, 8, 8, 2);
  ctx.fillRect(8, 10, 1, 1);
  ctx.fillRect(15, 10, 1, 1);
  // Eyes & Nose & Beard/Smile
  ctx.fillStyle = "#ffffff";
  ctx.fillRect(9, 11, 2, 1);
  ctx.fillRect(13, 11, 2, 1);
  ctx.fillStyle = "#48459e";
  ctx.fillRect(10, 11, 1, 1);
  ctx.fillRect(13, 11, 1, 1);
  ctx.fillStyle = "#aa765b";
  ctx.fillRect(11, 12, 2, 1);
  ctx.fillStyle = "#6c432d";
  ctx.fillRect(10, 14, 4, 1);
  ctx.fillRect(11, 13, 2, 1);

  // Classic Cyan Shirt Torso (16,16..40,32)
  ctx.fillStyle = "#00a6a6";
  ctx.fillRect(16, 16, 24, 16);
  ctx.fillStyle = "#008d8d";
  ctx.fillRect(20, 20, 8, 1);
  ctx.fillStyle = "#c6967a";
  ctx.fillRect(22, 20, 4, 1);

  // Classic Arms (40,16..56,32 & 32,48..48,64)
  ctx.fillStyle = "#00a6a6";
  ctx.fillRect(40, 16, 16, 8);
  ctx.fillRect(32, 48, 16, 8);
  ctx.fillStyle = "#c6967a";
  ctx.fillRect(40, 24, 16, 8);
  ctx.fillRect(32, 56, 16, 8);

  // Classic Indigo Jeans & Shoes (0,16..16,32 & 16,48..32,64)
  ctx.fillStyle = "#3f4699";
  ctx.fillRect(0, 16, 16, 16);
  ctx.fillRect(16, 48, 16, 16);
  ctx.fillStyle = "#6b6b6b";
  ctx.fillRect(0, 30, 16, 2);
  ctx.fillRect(16, 62, 16, 2);

  return canvas;
}

let cachedSteveAvatarUrl: string | null = null;
export function getClassicSteveAvatarDataUrl(): string {
  if (cachedSteveAvatarUrl) return cachedSteveAvatarUrl;
  const src = createClassicSteveSkinCanvas();
  const head = document.createElement("canvas");
  head.width = 8;
  head.height = 8;
  const hctx = head.getContext("2d")!;
  hctx.drawImage(src, 8, 8, 8, 8, 0, 0, 8, 8);
  cachedSteveAvatarUrl = head.toDataURL("image/png");
  return cachedSteveAvatarUrl;
}

export class SkinStageController {
  private container: HTMLElement;
  private canvas: HTMLCanvasElement;
  private viewer: SkinViewer;
  private defaultSkin: HTMLCanvasElement;
  private currentSlot: HTMLElement | null = null;
  private resizeObserver: ResizeObserver;
  private hatGroup: THREE.Group | null = null;
  private wingsGroup: THREE.Group | null = null;
  private auraGroup: THREE.Group | null = null;
  private auraFrameId = 0;
  private lastLoopMs = performance.now();
  private auraTimeSec = 0;
  private walking = false;
  private lastSkinReqId = 0;
  private pointerTargetX = 0;
  private pointerTargetY = 0;
  private smoothHeadYaw = 0;
  private smoothHeadPitch = 0;
  private isPointerDragging = false;
  /** Drag-to-rotate yaw (radians) with inertia, layered on top of the cursor body-follow. */
  private dragYaw = 0;
  private dragVelocity = 0;
  private bodyFollowYaw = 0;
  private lastDragX = 0;
  private lastDragMs = 0;
  private resettingYaw = false;
  private groundShadow: THREE.Mesh | null = null;
  private stageVisible = true;
  private windowFocused = document.hasFocus();
  /** Set while an opaque modal covers the stage: the loop is paused but the stage keeps its slot. */
  private suspended = false;
  private cachedRect: { left: number; top: number; width: number; height: number } = { left: 0, top: 0, width: 0, height: 0 };

  constructor(container: HTMLElement, canvas: HTMLCanvasElement) {
    this.container = container;
    this.canvas = canvas;
    this.defaultSkin = createClassicSteveSkinCanvas();

    this.viewer = new SkinViewer({
      canvas: this.canvas,
      width: 300,
      height: 360,
      skin: this.defaultSkin,
      zoom: 0.86,
      fov: 45,
      // Cap DPR at 2 so 4K / HiDPI screens do not multiply the WebGL fill cost
      pixelRatio: Math.min(window.devicePixelRatio || 1, 2),
    });

    this.viewer.autoRotate = false;
    this.viewer.controls.enableZoom = true;
    this.viewer.controls.enablePan = false;
    // The character itself turns on drag (turntable), the camera stays put.
    this.viewer.controls.enableRotate = false;
    this.createGroundShadow();
    this.viewer.animation = new IdleAnimation();

    this.resizeObserver = new ResizeObserver(() => {
      this.updatePositionFromSlot();
    });

    window.addEventListener("resize", () => this.updatePositionFromSlot());
    document.addEventListener("visibilitychange", () => this.updateRenderState());
    // Pause the WebGL loop while the launcher window is unfocused / minimized
    window.addEventListener("blur", () => {
      this.windowFocused = false;
      this.updateRenderState();
    });
    window.addEventListener("focus", () => {
      this.windowFocused = true;
      this.updateRenderState();
    });
    window.addEventListener("pointermove", (e) => {
      if (!this.stageVisible || document.hidden) return;
      const rect = this.cachedRect;
      if (rect.width > 10 && rect.height > 10) {
        const cx = rect.left + rect.width * 0.5;
        const cy = rect.top + rect.height * 0.34;
        const nx = Math.max(-1, Math.min(1, (e.clientX - cx) / Math.max(260, window.innerWidth * 0.45)));
        const ny = Math.max(-1, Math.min(1, (e.clientY - cy) / Math.max(220, window.innerHeight * 0.45)));
        this.pointerTargetX = nx;
        this.pointerTargetY = ny;
      }
    }, { passive: true });
    this.canvas.addEventListener("pointerdown", (e) => {
      if (e.button !== 0) return;
      this.isPointerDragging = true;
      this.resettingYaw = false;
      this.dragVelocity = 0;
      this.lastDragX = e.clientX;
      this.lastDragMs = performance.now();
      try {
        this.canvas.setPointerCapture(e.pointerId);
      } catch {
        /* ignore */
      }
    });
    this.canvas.addEventListener("pointermove", (e) => {
      if (!this.isPointerDragging) return;
      const now = performance.now();
      const dx = e.clientX - this.lastDragX;
      const dtSec = Math.max(0.001, (now - this.lastDragMs) / 1000);
      const delta = dx * 0.012;
      this.dragYaw += delta;
      // Smoothed angular velocity for the release fling
      this.dragVelocity = this.dragVelocity * 0.6 + (delta / dtSec) * 0.4;
      this.lastDragX = e.clientX;
      this.lastDragMs = now;
    });
    const endDrag = (e: PointerEvent) => {
      if (!this.isPointerDragging) return;
      this.isPointerDragging = false;
      // No fling if the pointer rested before release
      if (performance.now() - this.lastDragMs > 90) this.dragVelocity = 0;
      this.dragVelocity = Math.max(-14, Math.min(14, this.dragVelocity));
      try {
        this.canvas.releasePointerCapture(e.pointerId);
      } catch {
        /* ignore */
      }
    };
    this.canvas.addEventListener("pointerup", endDrag);
    this.canvas.addEventListener("pointercancel", endDrag);
    this.updateRenderState();
  }

  private customCapes: CustomCapeInfo[] = [];
  private cosmeticaCatalog: CosmeticaCatalogItem[] = [];
  private assetsCache = new Map<string, CosmeticaItemAssets>();
  private inFlightAssets = new Map<string, Promise<CosmeticaItemAssets | null>>();
  private shoulderGroup: THREE.Group | null = null;
  private applyTimer: number | null = null;
  private applySeq = 0;

  public setCustomCapes(capes: CustomCapeInfo[]): void {
    this.customCapes = capes;
  }

  public setCosmeticaCatalog(items: CosmeticaCatalogItem[]): void {
    this.cosmeticaCatalog = items;
  }

  public getCachedAssets(id: string): CosmeticaItemAssets | undefined {
    return this.assetsCache.get(id);
  }

  public async fetchItemAssets(item: CosmeticaCatalogItem): Promise<CosmeticaItemAssets | null> {
    const existing = this.assetsCache.get(item.id);
    if (existing) return existing;
    const pending = this.inFlightAssets.get(item.id);
    if (pending) return pending;

    const req = (async () => {
      try {
        const assets = await invoke<CosmeticaItemAssets>("cosmetica_get_item_assets", {
          id: item.id,
          textureUrl: item.textureUrl,
          thumbnailUrl: item.thumbnailUrl,
          modelUrl: item.modelUrl,
        });
        this.assetsCache.set(item.id, assets);
        return assets;
      } catch {
        return null;
      } finally {
        this.inFlightAssets.delete(item.id);
      }
    })();

    this.inFlightAssets.set(item.id, req);
    return req;
  }

  public toggleWalking(): boolean {
    this.walking = !this.walking;
    this.viewer.animation = this.walking ? new WalkingAnimation() : new IdleAnimation();
    return this.walking;
  }

  public resetCamera(): void {
    this.viewer.resetCameraPose();
    // Ease the character back to the front along the shortest way
    this.dragYaw = Math.atan2(Math.sin(this.dragYaw), Math.cos(this.dragYaw));
    this.dragVelocity = 0;
    this.resettingYaw = true;
  }

  public isWalking(): boolean {
    return this.walking;
  }

  /** Soft contact shadow under the feet (feet sit at y = -16 in skinview3d space). */
  private createGroundShadow(): void {
    const size = 128;
    const c = document.createElement("canvas");
    c.width = size;
    c.height = size;
    const ctx = c.getContext("2d");
    if (!ctx) return;
    const g = ctx.createRadialGradient(size / 2, size / 2, 0, size / 2, size / 2, size / 2);
    g.addColorStop(0, "rgba(0,0,0,0.62)");
    g.addColorStop(0.45, "rgba(0,0,0,0.32)");
    g.addColorStop(1, "rgba(0,0,0,0)");
    ctx.fillStyle = g;
    ctx.fillRect(0, 0, size, size);
    const tex = new THREE.CanvasTexture(c);
    const mat = new THREE.MeshBasicMaterial({ map: tex, transparent: true, depthWrite: false });
    const mesh = new THREE.Mesh(new THREE.PlaneGeometry(22, 14), mat);
    mesh.rotation.x = -Math.PI / 2;
    mesh.position.y = -16.05;
    mesh.renderOrder = -1;
    this.viewer.scene.add(mesh);
    this.groundShadow = mesh;
  }

  public syncToSlot(slot: HTMLElement | null): void {
    if (this.currentSlot) {
      this.resizeObserver.unobserve(this.currentSlot);
    }
    this.currentSlot = slot;
    if (!slot) {
      this.stageVisible = false;
      this.container.classList.add("is-hidden");
      this.updateRenderState();
      return;
    }
    this.stageVisible = true;
    this.resizeObserver.observe(slot);
    this.container.classList.remove("is-hidden");
    this.updateRenderState();
    requestAnimationFrame(() => this.updatePositionFromSlot());
  }

  private updateRenderState(): void {
    const active = this.stageVisible && !this.suspended && this.windowFocused && !document.hidden;
    this.viewer.renderPaused = !active;
    if (active) {
      if (this.auraFrameId === 0) {
        this.startAuraLoop();
      }
    } else if (this.auraFrameId !== 0) {
      cancelAnimationFrame(this.auraFrameId);
      this.auraFrameId = 0;
    }
  }

  /** Pauses / resumes rendering without moving the stage (e.g. while a full modal covers it). */
  public setSuspended(suspended: boolean): void {
    if (this.suspended === suspended) return;
    this.suspended = suspended;
    this.container.classList.toggle("is-suspended", suspended);
    this.updateRenderState();
  }

  public updatePositionFromSlot(): void {
    if (!this.currentSlot) return;
    const rect = this.currentSlot.getBoundingClientRect();
    if (rect.width < 20 || rect.height < 20) return;

    this.cachedRect = { left: rect.left, top: rect.top, width: rect.width, height: rect.height };
    const w = Math.round(rect.width);
    const h = Math.round(rect.height);
    this.container.style.transform = `translate3d(${Math.round(rect.left)}px, ${Math.round(rect.top)}px, 0)`;
    if (this.container.style.width !== `${w}px` || this.container.style.height !== `${h}px`) {
      this.container.style.width = `${w}px`;
      this.container.style.height = `${h}px`;
      this.viewer.setSize(w, h);
    }
  }

  public async applySkin(
    skinUrl: string | null,
    model: "classic" | "slim" = "classic",
    username?: string | null,
    uuid?: string | null
  ): Promise<void> {
    const reqId = ++this.lastSkinReqId;
    const modelType = model === "slim" ? "slim" : "default";
    if (skinUrl && skinUrl.startsWith("data:image/")) {
      // Locally uploaded skin (Cosmetics → Skin Model) – no network round trip
      try {
        await this.viewer.loadSkin(skinUrl, { model: modelType });
      } catch {
        if (reqId === this.lastSkinReqId) await this.viewer.loadSkin(this.defaultSkin, { model: modelType });
      }
      return;
    }
    if (!skinUrl && !username) {
      await this.viewer.loadSkin(this.defaultSkin, { model: modelType });
      return;
    }
    try {
      const dataUrl = await invoke<string | null>("fetch_skin_data_url", {
        skinUrl: skinUrl ?? null,
        username: username ?? null,
        uuid: uuid ?? null,
      });
      if (reqId !== this.lastSkinReqId) return;
      if (dataUrl) {
        await this.viewer.loadSkin(dataUrl, { model: modelType });
      } else {
        await this.viewer.loadSkin(this.defaultSkin, { model: modelType });
      }
    } catch {
      if (reqId !== this.lastSkinReqId) return;
      await this.viewer.loadSkin(this.defaultSkin, { model: modelType });
    }
  }

  public applyCosmetics(cosmetics: SelectedCosmetics): void {
    if (this.applyTimer !== null) {
      window.clearTimeout(this.applyTimer);
    }
    this.applyTimer = window.setTimeout(() => {
      this.applyTimer = null;
      void this.applyCosmeticsInternal(cosmetics);
    }, 100);
  }

  private async applyCosmeticsInternal(cosmetics: SelectedCosmetics): Promise<void> {
    const seq = ++this.applySeq;

    // 1. Cape (from local custom PNG or cached Cosmetica base64 PNG — zero CORS)
    if (cosmetics.cape) {
      if (cosmetics.cape.startsWith("custom:")) {
        const customCape = this.customCapes.find((c) => c.id === cosmetics.cape);
        if (customCape) {
          this.viewer.loadCape(customCape.data_url);
        } else {
          this.viewer.resetCape();
        }
      } else {
        const cosItem = this.cosmeticaCatalog.find((c) => c.id === cosmetics.cape);
        if (cosItem) {
          const assets = await this.fetchItemAssets(cosItem);
          if (seq !== this.applySeq) return;
          if (assets?.textureDataUrl) {
            this.viewer.loadCape(assets.textureDataUrl);
          } else {
            this.viewer.resetCape();
          }
        } else {
          this.viewer.resetCape();
        }
      }
    } else {
      this.viewer.resetCape();
    }

    // 2. Hat (Blockbench JSON + nearest-neighbor texture)
    this.clearHat();
    if (cosmetics.hat) {
      const item = this.cosmeticaCatalog.find((c) => c.id === cosmetics.hat);
      if (item) {
        const grp = await this.buildCosmeticaModelGroup(item, seq, "hat");
        if (seq !== this.applySeq) {
          this.disposeGroup(grp);
          return;
        }
        if (grp) {
          this.hatGroup = grp;
          this.viewer.playerObject.skin.head.add(this.hatGroup);
        }
      }
    }

    // 3. Wings (Blockbench JSON + nearest-neighbor texture)
    this.clearWings();
    if (cosmetics.wings) {
      const item = this.cosmeticaCatalog.find((c) => c.id === cosmetics.wings);
      if (item) {
        const grp = await this.buildCosmeticaModelGroup(item, seq, "body");
        if (seq !== this.applySeq) {
          this.disposeGroup(grp);
          return;
        }
        if (grp) {
          this.wingsGroup = grp;
          this.viewer.playerObject.skin.body.add(this.wingsGroup);
        }
      }
    }

    // 4. Shoulder Buddy (Blockbench JSON + nearest-neighbor texture)
    this.clearShoulder();
    if (cosmetics.shoulder) {
      const item = this.cosmeticaCatalog.find((c) => c.id === cosmetics.shoulder);
      if (item) {
        const grp = await this.buildCosmeticaModelGroup(item, seq, "shoulder");
        if (seq !== this.applySeq) {
          this.disposeGroup(grp);
          return;
        }
        if (grp) {
          this.shoulderGroup = grp;
          this.viewer.playerObject.skin.body.add(this.shoulderGroup);
        }
      }
    }

    this.clearAura();
  }

  private async buildCosmeticaModelGroup(item: CosmeticaCatalogItem, seq: number, slotType: "hat" | "body" | "shoulder"): Promise<THREE.Group | null> {
    if (!item.modelUrl || !item.textureUrl) {
      return null;
    }
    const assets = await this.fetchItemAssets(item);
    if (seq !== this.applySeq || !assets?.modelJson || !assets?.textureDataUrl) {
      return null;
    }

    let parsed: {
      texture_size?: number[];
      resolution?: { width?: number; height?: number };
      elements?: Array<{
        from?: number[];
        to?: number[];
        rotation?: { origin?: number[]; axis?: string; angle?: number };
        faces?: Record<string, { uv?: number[]; rotation?: number }>;
      }>;
    };
    try {
      parsed = JSON.parse(assets.modelJson);
    } catch (err) {
      console.warn(`[Cosmetica] Uszkodzony JSON modelu ${item.id}:`, err);
      return null;
    }

    if (!Array.isArray(parsed.elements) || parsed.elements.length === 0) {
      console.warn(`[Cosmetica] Model ${item.id} has no elements — skipping.`);
      return null;
    }

    const tex = await new THREE.TextureLoader().loadAsync(assets.textureDataUrl);
    if (seq !== this.applySeq) {
      tex.dispose();
      return null;
    }
    tex.magFilter = THREE.NearestFilter;
    tex.minFilter = THREE.NearestFilter;
    tex.colorSpace = THREE.SRGBColorSpace;
    tex.generateMipmaps = false;
    tex.needsUpdate = true;

    const frames = Math.max(1, item.frames || 1);
    const resW = parsed.texture_size?.[0] ?? parsed.resolution?.width ?? 16;
    const resH = parsed.texture_size?.[1] ?? parsed.resolution?.height ?? 16;
    const mat = new THREE.MeshStandardMaterial({
      map: tex,
      transparent: true,
      alphaTest: 0.1,
      side: THREE.DoubleSide,
      roughness: 0.65,
    });

    const root = new THREE.Group();
    let maxY = -Infinity;
    let minX = Infinity;
    let maxX = -Infinity;
    let minZ = Infinity;
    let maxZ = -Infinity;
    for (const el of parsed.elements) {
      if (!el.from || !el.to || el.from.length < 3 || el.to.length < 3) continue;
      minX = Math.min(minX, el.from[0], el.to[0]);
      maxX = Math.max(maxX, el.from[0], el.to[0]);
      maxY = Math.max(maxY, el.from[1], el.to[1]);
      minZ = Math.min(minZ, el.from[2], el.to[2]);
      maxZ = Math.max(maxZ, el.from[2], el.to[2]);
    }
    const playerSpace = maxY > 16.01;
    const centeredLocal = minX < -0.5 && maxX < 8.5 && minZ < -0.5 && maxZ < 8.5;
    let pivotX = centeredLocal ? 0 : 8;
    let pivotZ = centeredLocal ? 0 : 8;
    let pivotY = 8;
    if (slotType === "hat") {
      pivotY = playerSpace ? 24 : 0;
    } else if (slotType === "shoulder") {
      pivotX = playerSpace ? ((item.offset?.[0] ?? 0) < 0 ? 2 : 14) : 8;
      pivotY = playerSpace ? 24 : 8;
    } else {
      pivotY = playerSpace ? 18 : (centeredLocal ? 0 : 10);
    }

    if (slotType === "shoulder") {
      const sx = (item.offset?.[0] ?? 0) < 0 ? -6 : 6;
      root.position.set(sx, 6, 0);
    } else {
      const oxOff = item.offset?.[0] ?? 0;
      const oyOff = item.offset?.[1] ?? 0;
      const ozOff = item.offset?.[2] ?? 0;
      root.position.set(oxOff, oyOff, ozOff);
    }

    const faceOrder = ["east", "west", "up", "down", "south", "north"];
    let validCount = 0;

    for (const el of parsed.elements) {
      if (!el.from || !el.to || el.from.length < 3 || el.to.length < 3) continue;
      const [x1, y1, z1] = el.from;
      const [x2, y2, z2] = el.to;
      const w = Math.max(0.05, Math.abs(x2 - x1));
      const h = Math.max(0.05, Math.abs(y2 - y1));
      const d = Math.max(0.05, Math.abs(z2 - z1));

      const geo = new THREE.BoxGeometry(w, h, d);
      const uvAttr = geo.attributes.uv as THREE.BufferAttribute;

      for (let f = 0; f < 6; f++) {
        const faceName = faceOrder[f];
        const faceData = el.faces?.[faceName];
        const base = f * 4;
        if (!faceData?.uv || faceData.uv.length < 4) {
          for (let k = 0; k < 4; k++) uvAttr.setXY(base + k, 0, 0);
          continue;
        }
        const [u1Raw, v1Raw, u2Raw, v2Raw] = faceData.uv;
        const uvDenomX = u1Raw > 16 || u2Raw > 16 ? resW : 16;
        const uvDenomY = v1Raw > 16 || v2Raw > 16 ? resH : 16;
        const u1 = u1Raw / uvDenomX;
        const u2 = u2Raw / uvDenomX;
        const vTop = 1 - (v1Raw / uvDenomY) / frames;
        const vBot = 1 - (v2Raw / uvDenomY) / frames;

        uvAttr.setXY(base + 0, u1, vTop);
        uvAttr.setXY(base + 1, u2, vTop);
        uvAttr.setXY(base + 2, u1, vBot);
        uvAttr.setXY(base + 3, u2, vBot);
      }
      uvAttr.needsUpdate = true;

      const mesh = new THREE.Mesh(geo, mat);
      const cx = (x1 + x2) * 0.5 - pivotX;
      const cy = (y1 + y2) * 0.5 - pivotY;
      const cz = (z1 + z2) * 0.5 - pivotZ;

      if (el.rotation && el.rotation.angle) {
        const pivot = new THREE.Group();
        const [rox, roy, roz] = el.rotation.origin ?? [pivotX, pivotY, pivotZ];
        const px = rox - pivotX;
        const py = roy - pivotY;
        const pz = roz - pivotZ;
        pivot.position.set(px, py, pz);
        mesh.position.set(cx - px, cy - py, cz - pz);
        const rad = (el.rotation.angle * Math.PI) / 180;
        if (el.rotation.axis === "x") pivot.rotation.x = rad;
        else if (el.rotation.axis === "y") pivot.rotation.y = rad;
        else if (el.rotation.axis === "z") pivot.rotation.z = rad;
        pivot.add(mesh);
        root.add(pivot);
      } else {
        mesh.position.set(cx, cy, cz);
        root.add(mesh);
      }
      validCount++;
    }

    if (validCount === 0) {
      this.disposeGroup(root);
      mat.dispose();
      tex.dispose();
      return null;
    }
    return root;
  }

  private disposeGroup(group: THREE.Group | null): void {
    if (!group) return;
    group.traverse((obj) => {
      if (obj instanceof THREE.Mesh) {
        obj.geometry.dispose();
        const mats = Array.isArray(obj.material) ? obj.material : [obj.material];
        for (const m of mats) {
          if (m && "map" in m && (m as THREE.MeshStandardMaterial).map) {
            (m as THREE.MeshStandardMaterial).map?.dispose();
          }
          m?.dispose();
        }
      }
    });
  }

  private clearHat(): void {
    if (this.hatGroup) {
      this.viewer.playerObject.skin.head.remove(this.hatGroup);
      this.disposeGroup(this.hatGroup);
      this.hatGroup = null;
    }
  }

  private clearWings(): void {
    if (this.wingsGroup) {
      this.viewer.playerObject.skin.body.remove(this.wingsGroup);
      this.disposeGroup(this.wingsGroup);
      this.wingsGroup = null;
    }
  }

  private clearShoulder(): void {
    if (this.shoulderGroup) {
      this.viewer.playerObject.skin.body.remove(this.shoulderGroup);
      this.disposeGroup(this.shoulderGroup);
      this.shoulderGroup = null;
    }
  }

  private clearAura(): void {
    if (this.auraGroup) {
      this.viewer.playerWrapper.remove(this.auraGroup);
      this.disposeGroup(this.auraGroup);
      this.auraGroup = null;
    }
  }

  private startAuraLoop(): void {
    const tick = (now: number) => {
      const dt = Math.min(0.05, Math.max(0.0001, (now - this.lastLoopMs) / 1000));
      this.lastLoopMs = now;
      this.auraTimeSec += dt;
      const t = this.auraTimeSec;

      // Smooth non-inverted cursor head/body tracking
      const ease = Math.min(1, dt * 10);
      this.smoothHeadYaw += (this.pointerTargetX * 0.42 - this.smoothHeadYaw) * ease;
      this.smoothHeadPitch += (this.pointerTargetY * 0.24 - this.smoothHeadPitch) * ease;
      const head = this.viewer.playerObject?.skin?.head;
      if (head) {
        head.rotation.y = this.smoothHeadYaw;
        head.rotation.x = this.smoothHeadPitch;
      }
      if (this.viewer.playerWrapper) {
        if (!this.isPointerDragging) {
          this.bodyFollowYaw += (this.smoothHeadYaw * 0.28 - this.bodyFollowYaw) * Math.min(1, dt * 5);
          if (this.resettingYaw) {
            this.dragYaw += (0 - this.dragYaw) * Math.min(1, dt * 9);
            if (Math.abs(this.dragYaw) < 0.002) {
              this.dragYaw = 0;
              this.resettingYaw = false;
            }
          } else if (this.dragVelocity !== 0) {
            this.dragYaw += this.dragVelocity * dt;
            this.dragVelocity *= Math.exp(-4.5 * dt);
            if (Math.abs(this.dragVelocity) < 0.02) this.dragVelocity = 0;
          }
        }
        this.viewer.playerWrapper.rotation.y = this.dragYaw + this.bodyFollowYaw;
      }

      if (this.auraGroup) {
        this.auraGroup.rotation.y = t * 1.4;
        this.auraGroup.children.forEach((child, i) => {
          const base = i < 4 ? -13.0 : -2.5;
          child.position.y = base + Math.sin(t * 2.6 + i * 1.1) * 1.5;
          child.rotation.x = t * 1.8 + i;
          child.rotation.y = t * 2.1;
        });
      }
      if (this.wingsGroup) {
        const flap = Math.sin(t * 3.4) * 0.16;
        if (this.wingsGroup.children[0]) {
          this.wingsGroup.children[0].rotation.y = 0.42 + flap;
        }
        if (this.wingsGroup.children[1]) {
          this.wingsGroup.children[1].rotation.y = -0.42 - flap;
        }
      }
      this.auraFrameId = requestAnimationFrame(tick);
    };
    this.lastLoopMs = performance.now();
    this.auraFrameId = requestAnimationFrame(tick);
  }

  public dispose(): void {
    cancelAnimationFrame(this.auraFrameId);
    if (this.groundShadow) {
      this.groundShadow.geometry.dispose();
      const m = this.groundShadow.material as THREE.MeshBasicMaterial;
      m.map?.dispose();
      m.dispose();
    }
    this.resizeObserver.disconnect();
    this.viewer.dispose();
  }
}
