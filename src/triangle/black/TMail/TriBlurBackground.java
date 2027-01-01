package triangle.black.TMail;

import arc.Core;
import arc.graphics.Blending;
import arc.graphics.Color;
import arc.graphics.Gl;
import arc.graphics.GL20;
import arc.graphics.GL30;
import arc.graphics.Pixmap;
import arc.graphics.Texture;
import arc.graphics.g2d.Draw;
import arc.graphics.gl.FrameBuffer;
import arc.graphics.gl.Shader;
import arc.scene.Element;
import arc.scene.event.Touchable;
import arc.util.Log;
import mindustry.gen.Tex;
import triangle.black.TriSetting;

/**
 * 全屏毛玻璃背景：每帧从当前默认帧缓冲捕获毛玻璃节点下方的画面，降采样后做可分离高斯模糊，
 * 再用最终合成 shader 叠加饱和度、黑色雾化填充、黑色着色、内缘高光、斜向柔光、暗角与细颗粒磨砂噪声。
 *
 * <p>默认使用动态模式：每帧更新捕获与模糊链，并在 GL30 可用时
 * 用 glBlitFramebuffer 直接把默认帧缓冲缩到 1/4 模糊 FBO；设置“开启静态毛玻璃效果”后仅在首帧
 * （或窗口尺寸变化后）计算一次模糊并释放中间 FBO，之后每帧只执行最终合成。
 *
 * <p>注意：arc 的 Shader 构造自带 preprocessor 处理 GL_ES 精度，源码里禁止写 #ifdef GL_ES，
 * 否则构造直接抛 ArcRuntimeException（"Shader contains GL_ES specific code"）。
 */
public class TriBlurBackground extends Element{

    /** 背景叠加层（压暗遮罩）的渐显上限；不参与毛玻璃质感。 */
    private static final float MAX_ALPHA = 0.1f;
    /** 透明度渐入速度（每秒）。 */
    private static final float ALPHA_SPEED = 1.2f;
    /** 打开页面时毛玻璃从 0 增强到 1 的基准时长（秒，按 Tmail 动画倍率缩放）。 */
    private static final float OPEN_FADE_DURATION = 0.55f;

    /** 模糊链降采样倍数：全分辨率捕获后降到 1/4 再做模糊。 */
    private static final int DOWNSCALE = 4;
    /** 降采样 FBO 的最小边长。 */
    private static final int MIN_FBO_SIZE = 64;
    /** 可分离高斯模糊迭代轮数（每轮包含水平 + 竖直 pass）。 */
    private static final int BLUR_ITERATIONS = 2;

    // 最终合成参数（集中放在这里便于微调视觉效果）
    private static final float SATURATION = 1.45f;
    private static final float FILL_AMOUNT = 0.085f;
    private static final float FILL_R = 0.0f, FILL_G = 0.0f, FILL_B = 0.0f;
    /** 自适应黑色着色：目标背景亮度、基准强度、亮度偏离增益与上下限。 */
    private static final float SHADE_TARGET_LUMA = 0.10f;//目标背景亮度
    private static final float SHADE_BASE = 0.50f;//目标亮度附近的着色强度
    private static final float SHADE_GAIN = 0.55f;//亮度偏离目标的调节幅度
    private static final float SHADE_MIN = 0.04f;//暗背景最低着色
    private static final float SHADE_MAX = 0.88f;//亮背景最高着色
    private static final float VIGNETTE = 0.23f;
    private static final float RIM_STRENGTH = 0.05f;
    private static final float SHEEN_STRENGTH = 0.045f;
    private static final float GRAIN_STRENGTH = 0.018f;

    // 全分辨率捕获源（仅 GL20 回退路径与静态模式中间缓冲使用；GL30 直接 blit 时为 null）
    private FrameBuffer captureFbo;
    // 1/4 分辨率 ping-pong FBO，blurFbo 始终保存最终模糊结果
    private FrameBuffer blurFbo;
    private FrameBuffer tempFbo;
    // 1×1 背景亮度统计结果（8×8 多点评测后取平均）
    private FrameBuffer metricFbo;
    private int captureWidth, captureHeight;
    private int blurWidth, blurHeight;
    private GL30 gl30;
    private boolean directBlit;
    private boolean metricValid;

    private float alpha;
    /** 毛玻璃整体效果强度 0..1：打开时渐入，退出时跟随页面退场渐出。 */
    private float effectProgress;
    private float openDuration;
    private float openElapsed;
    private boolean exiting;
    private float exitDuration;
    private float exitElapsed;
    private float exitStartProgress;
    /** 创建时读取：true 表示只计算一次模糊并缓存结果。 */
    private boolean staticMode;
    /** 当前 blurFbo 是否已经包含有效模糊结果。 */
    private boolean prepared;
    private boolean logged;

    // 共用全屏四边形顶点 shader
    private static Shader blurShader;
    private static Shader downsampleShader;
    private static Shader compositeShader;
    private static Shader metricShader;
    private static boolean shaderFailed = false;
    private static boolean metricShaderFailed = false;

    private static final String QUAD_VERT =
        "attribute vec4 a_position;\n" +
        "attribute vec2 a_texCoord0;\n" +
        "varying vec2 v_texCoord0;\n" +
        "void main(){\n" +
        "  v_texCoord0 = a_texCoord0;\n" +
        "  gl_Position = a_position;\n" +
        "}\n";

    /** 全分辨率捕获 → 1/4 分辨率：4 个线性采样点覆盖 4x4 源像素，减少动态背景细碎闪烁。 */
    private static final String DOWNSAMPLE_FRAG =
        "uniform sampler2D u_texture;\n" +
        "uniform vec2 u_texel;\n" +
        "varying vec2 v_texCoord0;\n" +
        "void main(){\n" +
        "  vec2 d = u_texel;\n" +
        "  vec3 c = texture2D(u_texture, v_texCoord0 + vec2(-d.x, -d.y)).rgb;\n" +
        "  c += texture2D(u_texture, v_texCoord0 + vec2(d.x, -d.y)).rgb;\n" +
        "  c += texture2D(u_texture, v_texCoord0 + vec2(-d.x, d.y)).rgb;\n" +
        "  c += texture2D(u_texture, v_texCoord0 + vec2(d.x, d.y)).rgb;\n" +
        "  gl_FragColor = vec4(c * 0.25, 1.0);\n" +
        "}\n";

    /** 单方向可分离高斯模糊（线性采样优化的 5 抽样核）。 */
    private static final String BLUR_FRAG =
        "uniform sampler2D u_texture;\n" +
        "uniform vec2 u_texel;\n" +
        "uniform vec2 u_direction;\n" +
        "varying vec2 v_texCoord0;\n" +
        "void main(){\n" +
        "  vec2 off = u_texel * u_direction;\n" +
        "  vec3 c = texture2D(u_texture, v_texCoord0).rgb * 0.2270270270;\n" +
        "  c += texture2D(u_texture, v_texCoord0 + off * 1.3846153846).rgb * 0.3162162162;\n" +
        "  c += texture2D(u_texture, v_texCoord0 - off * 1.3846153846).rgb * 0.3162162162;\n" +
        "  c += texture2D(u_texture, v_texCoord0 + off * 3.2307692308).rgb * 0.0702702703;\n" +
        "  c += texture2D(u_texture, v_texCoord0 - off * 3.2307692308).rgb * 0.0702702703;\n" +
        "  gl_FragColor = vec4(c, 1.0);\n" +
        "}\n";

    /** 背景亮度统计：渲染到 1×1 FBO，对模糊后的背景做 8×8 多点评测并输出平均亮度。 */
    private static final String METRIC_FRAG =
        "uniform sampler2D u_texture;\n" +
        "uniform float u_saturation;\n" +
        "uniform float u_fillAmount;\n" +
        "uniform vec3 u_fillColor;\n" +
        "void main(){\n" +
        "  float total = 0.0;\n" +
        "  for(int y = 0; y < 8; y++){\n" +
        "    for(int x = 0; x < 8; x++){\n" +
        "      vec2 uv = (vec2(float(x), float(y)) + vec2(0.5)) / 8.0;\n" +
        "      vec3 c = texture2D(u_texture, uv).rgb;\n" +
        "      float luma = dot(c, vec3(0.2126, 0.7152, 0.0722));\n" +
        "      c = mix(vec3(luma), c, u_saturation);\n" +
        "      c = mix(c, u_fillColor, u_fillAmount);\n" +
        "      total += dot(c, vec3(0.2126, 0.7152, 0.0722));\n" +
        "    }\n" +
        "  }\n" +
        "  float avg = total / 64.0;\n" +
        "  gl_FragColor = vec4(avg, avg, avg, 1.0);\n" +
        "}\n";

    /** 最终合成：饱和度 + 黑色雾化填充 + 自适应黑色着色 + 斜向柔光 + 内缘高光 + 暗角 + 静态磨砂颗粒。 */
    private static final String COMPOSITE_FRAG =
        "uniform sampler2D u_texture;\n" +
        "uniform sampler2D u_metric;\n" +
        "uniform float u_aspect;\n" +
        "uniform float u_saturation;\n" +
        "uniform float u_fillAmount;\n" +
        "uniform vec3 u_fillColor;\n" +
        "uniform float u_shadeTarget;\n" +
        "uniform float u_shadeBase;\n" +
        "uniform float u_shadeGain;\n" +
        "uniform float u_shadeMin;\n" +
        "uniform float u_shadeMax;\n" +
        "uniform float u_metricValid;\n" +
        "uniform float u_progress;\n" +
        "uniform float u_vignette;\n" +
        "uniform float u_rim;\n" +
        "uniform float u_sheen;\n" +
        "uniform float u_grain;\n" +
        "varying vec2 v_texCoord0;\n" +
        "float hash21(vec2 p){\n" +
        "  p = fract(p * vec2(123.34, 456.21));\n" +
        "  p += dot(p, p + 45.32);\n" +
        "  return fract(p.x * p.y);\n" +
        "}\n" +
        "void main(){\n" +
        "  vec3 c = texture2D(u_texture, v_texCoord0).rgb;\n" +
        "  float luma = dot(c, vec3(0.2126, 0.7152, 0.0722));\n" +
        "  c = mix(vec3(luma), c, u_saturation);\n" +
        "  c = mix(c, u_fillColor, u_fillAmount);\n" +
        "  float avgLuma = texture2D(u_metric, vec2(0.5)).r;\n" +
        "  avgLuma = mix(u_shadeTarget, avgLuma, u_metricValid);\n" +
        "  float shade = clamp(u_shadeBase + (avgLuma - u_shadeTarget) * u_shadeGain, u_shadeMin, u_shadeMax);\n" +
        "  c = mix(c, vec3(0.0), shade);\n" +
        "  float sheen = pow(clamp((1.0 - v_texCoord0.x) * 0.55 + v_texCoord0.y * 0.45, 0.0, 1.0), 3.0) * u_sheen;\n" +
        "  c += vec3(0.72, 0.84, 1.0) * sheen;\n" +
        "  vec2 edge = min(v_texCoord0, 1.0 - v_texCoord0);\n" +
        "  float rim = 1.0 - smoothstep(0.0, 0.012, min(edge.x, edge.y));\n" +
        "  c += vec3(0.60, 0.78, 1.0) * (rim * rim * u_rim);\n" +
        "  vec2 q = (v_texCoord0 - 0.5) * vec2(u_aspect, 1.0);\n" +
        "  float radius = length(q) / length(vec2(u_aspect, 1.0) * 0.5);\n" +
        "  float vig = 1.0 - smoothstep(0.35, 1.0, radius) * u_vignette;\n" +
        "  c *= vig;\n" +
        "  float n = hash21(gl_FragCoord.xy) - 0.5;\n" +
        "  c += vec3(n * u_grain);\n" +
        "  gl_FragColor = vec4(clamp(c, 0.0, 1.0), clamp(u_progress, 0.0, 1.0));\n" +
        "}\n";

    @SuppressWarnings("this-escape")
    public TriBlurBackground(){
        float w = Core.graphics.getWidth(), h = Core.graphics.getHeight();
        setSize(w, h);
        setPosition(0f, 0f);
        touchable = Touchable.disabled;
        staticMode = TriSetting.tmailStaticBlur();
        openDuration = OPEN_FADE_DURATION / Math.max(0.0001f, TriSetting.tmailAnimMultiplier());
    }

    /** 与页面退场同步开始减弱毛玻璃；duration 秒后降到 0，实际 FBO 释放在 Element.remove() 中完成。 */
    public void beginExit(float duration){
        if(exiting) return;
        exiting = true;
        exitDuration = Math.max(0.0001f, duration);
        exitElapsed = 0f;
        exitStartProgress = Math.max(0f, Math.min(1f, effectProgress));
    }

    @Override
    public boolean remove(){
        disposeFbo();
        return super.remove();
    }

    /** 释放全部 FBO；Tmail 关闭时通过 remove() 自动调用。 */
    public void disposeFbo(){
        if(captureFbo != null){
            captureFbo.dispose();
            captureFbo = null;
        }
        if(tempFbo != null){
            tempFbo.dispose();
            tempFbo = null;
        }
        if(blurFbo != null){
            blurFbo.dispose();
            blurFbo = null;
        }
        if(metricFbo != null){
            metricFbo.dispose();
            metricFbo = null;
        }
        captureWidth = captureHeight = 0;
        blurWidth = blurHeight = 0;
        prepared = false;
        metricValid = false;
    }

    /** 静态模式完成一次模糊后释放采集/临时缓冲，仅保留最终模糊结果 blurFbo。 */
    private void releaseIntermediates(){
        if(captureFbo != null){
            captureFbo.dispose();
            captureFbo = null;
        }
        if(tempFbo != null){
            tempFbo.dispose();
            tempFbo = null;
        }
    }

    @Override
    public void act(float delta){
        // 兜底遮罩渐深（仅 shader/FBO 失败时可见）
        alpha = Math.min(alpha + delta * ALPHA_SPEED, MAX_ALPHA);

        if(exiting){
            exitElapsed += delta;
            float t = Math.min(1f, exitElapsed / exitDuration);
            // 与内容列表退场相同的加速曲线，让毛玻璃跟随页面退场同步减弱
            float eased = t * t;
            effectProgress = exitStartProgress * (1f - eased);
            if(t >= 1f) effectProgress = 0f;
        }else if(effectProgress < 1f){
            openElapsed += delta;
            float t = Math.min(1f, openElapsed / openDuration);
            // 先快后慢地增强到目标效果
            float eased = 1f - (1f - t) * (1f - t);
            effectProgress = eased;
            if(t >= 1f) effectProgress = 1f;
        }
    }

    @Override
    public void draw(){
        Draw.flush();
        if(!ensureShaders() || !ensureTargets()){
            drawFallback();
            return;
        }

        boolean needBlur = !staticMode || !prepared;
        if(needBlur){
            if(!runBlurChain()){
                drawFallback();
                return;
            }
            metricValid = ensureMetricShader() && runMetricPass();
            prepared = true;
            if(staticMode){
                releaseIntermediates();
            }
        }

        if(!logged){
            logged = true;
            Log.debug("TMail blur draw ready (" + (staticMode ? "static" : "dynamic") + ")");
        }

        // 最终合成（必须先 bind shader 再设置 uniform；u_progress 仅控制开关页过渡，MAX_ALPHA 不参与毛玻璃）
        compositeShader.bind();
        compositeShader.setUniformf("u_aspect", captureWidth / (float)Math.max(1, captureHeight));
        compositeShader.setUniformf("u_saturation", SATURATION);
        compositeShader.setUniformf("u_fillAmount", FILL_AMOUNT);
        compositeShader.setUniformf("u_fillColor", FILL_R, FILL_G, FILL_B);
        compositeShader.setUniformf("u_shadeTarget", SHADE_TARGET_LUMA);
        compositeShader.setUniformf("u_shadeBase", SHADE_BASE);
        compositeShader.setUniformf("u_shadeGain", SHADE_GAIN);
        compositeShader.setUniformf("u_shadeMin", SHADE_MIN);
        compositeShader.setUniformf("u_shadeMax", SHADE_MAX);
        compositeShader.setUniformf("u_metricValid", metricValid ? 1f : 0f);
        compositeShader.setUniformf("u_progress", effectProgress);
        compositeShader.setUniformi("u_metric", 1);
        metricFbo.getTexture().bind(1);
        compositeShader.setUniformf("u_vignette", VIGNETTE);
        compositeShader.setUniformf("u_rim", RIM_STRENGTH);
        compositeShader.setUniformf("u_sheen", SHEEN_STRENGTH);
        compositeShader.setUniformf("u_grain", GRAIN_STRENGTH);
        // Draw.blit 直接走 ScreenQuad，不经过 batch.flush，因此需要显式应用最终合成的混合状态
        Blending.normal.apply();
        Draw.blit(blurFbo, compositeShader);
        // 解除 1×1 统计纹理在 unit 1 的绑定，避免后续重建 metricFbo 时产生纹理反馈问题
        Gl.activeTexture(GL20.GL_TEXTURE1);
        Gl.bindTexture(GL20.GL_TEXTURE_2D, 0);
        Gl.activeTexture(GL20.GL_TEXTURE0);
    }

    private void drawFallback(){
        // 兜底：即使捕获/shader 失败，也渲染半透明黑背景（渐深），保证有背景效果
        Draw.color(0f, 0f, 0f, alpha * 0.6f);
        Tex.whiteui.draw(x, y, width, height);
        Draw.color();
    }

    /**
     * 按当前后缓冲物理像素尺寸准备 FBO；窗口尺寸变化时重建整条链。
     * 静态模式首帧后保留 blurFbo，因此这里不会再触发重建。
     */
    private boolean ensureTargets(){
        int bw = Math.max(1, Core.graphics.getBackBufferWidth());
        int bh = Math.max(1, Core.graphics.getBackBufferHeight());
        if(bw <= 1 || bh <= 1) return false;

        if(blurFbo != null && captureWidth == bw && captureHeight == bh){
            return true;
        }

        disposeFbo();
        try{
            int qw = Math.max(bw / DOWNSCALE, MIN_FBO_SIZE);
            int qh = Math.max(bh / DOWNSCALE, MIN_FBO_SIZE);
            gl30 = Core.graphics.isGL30Available() ? Core.graphics.getGL30() : null;
            directBlit = gl30 != null;
            if(!directBlit){
                captureFbo = new FrameBuffer(Pixmap.Format.rgba8888, bw, bh, false);
                configure(captureFbo);
            }
            blurFbo = new FrameBuffer(Pixmap.Format.rgba8888, qw, qh, false);
            tempFbo = new FrameBuffer(Pixmap.Format.rgba8888, qw, qh, false);
            metricFbo = new FrameBuffer(Pixmap.Format.rgba8888, 1, 1, false);
            configure(blurFbo);
            configure(tempFbo);
            configure(metricFbo);
            captureWidth = bw;
            captureHeight = bh;
            blurWidth = qw;
            blurHeight = qh;
            prepared = false;
            return true;
        }catch(Throwable t){
            Log.err("TMail blur FBO init failed: " + t);
            disposeFbo();
            return false;
        }
    }

    private static void configure(FrameBuffer fbo){
        fbo.getTexture().setFilter(Texture.TextureFilter.linear, Texture.TextureFilter.linear);
        fbo.getTexture().setWrap(Texture.TextureWrap.clampToEdge);
    }

    /**
     * 动态完整模糊链：
     * - GL30：默认帧缓冲 → blurFbo（glBlitFramebuffer 直接缩放降采样）
     * - GL20 回退：默认帧缓冲 → captureFbo（glCopyTexSubImage2D）→ blurFbo（降采样 shader）
     * 之后做多轮水平/竖直高斯 ping-pong → blurFbo（最终模糊结果）。
     */
    private boolean runBlurChain(){
        Draw.blend(Blending.disabled);
        Blending.disabled.apply();
        try{
            Draw.flush();
            if(directBlit && gl30 != null){
                // 1+2. 直接把默认帧缓冲缩放到 1/4 的 blurFbo，跳过全分辨率捕获纹理与降采样 pass
                blurFbo.begin(Color.clear);
                gl30.glBindFramebuffer(GL30.GL_READ_FRAMEBUFFER, 0);
                gl30.glBlitFramebuffer(
                    0, 0, captureWidth, captureHeight,
                    0, 0, blurWidth, blurHeight,
                    GL20.GL_COLOR_BUFFER_BIT, GL20.GL_LINEAR
                );
                blurFbo.end();
            }else{
                // 1. 复制当前默认帧缓冲中已经绘制好的下层画面；blur 节点位于 Tmail 界面下方，因此不会递归包含自身/Tmail UI
                captureFbo.getTexture().bind(0);
                Gl.copyTexSubImage2D(Gl.texture2d, 0, 0, 0, 0, 0, captureWidth, captureHeight);

                // 2. 全分辨率 → 1/4 分辨率降采样
                blurFbo.begin(Color.clear);
                downsampleShader.bind();
                downsampleShader.setUniformf("u_texel", 1f / captureWidth, 1f / captureHeight);
                Draw.blit(captureFbo, downsampleShader);
                blurFbo.end();
            }

            // 3. 两轮可分离高斯模糊
            for(int i = 0; i < BLUR_ITERATIONS; i++){
                blurPass(blurFbo, tempFbo, 1f, 0f);
                blurPass(tempFbo, blurFbo, 0f, 1f);
            }
            return true;
        }catch(Throwable t){
            Log.err("TMail blur pipeline failed: " + t);
            return false;
        }finally{
            Draw.blend(Blending.normal);
            Blending.normal.apply();
        }
    }

    private void blurPass(FrameBuffer src, FrameBuffer dst, float dx, float dy){
        dst.begin(Color.clear);
        blurShader.bind();
        blurShader.setUniformf("u_texel", 1f / blurWidth, 1f / blurHeight);
        blurShader.setUniformf("u_direction", dx, dy);
        Draw.blit(src, blurShader);
        dst.end();
    }

    /** 对模糊结果做 8×8 多点亮度统计，写入 1×1 metricFbo。 */
    private boolean runMetricPass(){
        if(metricShader == null || metricFbo == null) return false;
        Draw.blend(Blending.disabled);
        Blending.disabled.apply();
        try{
            Draw.flush();
            metricFbo.begin(Color.clear);
            metricShader.bind();
            metricShader.setUniformf("u_saturation", SATURATION);
            metricShader.setUniformf("u_fillAmount", FILL_AMOUNT);
            metricShader.setUniformf("u_fillColor", FILL_R, FILL_G, FILL_B);
            Draw.blit(blurFbo, metricShader);
            metricFbo.end();
            return true;
        }catch(Throwable t){
            Log.err("TMail blur metric pass failed: " + t);
            return false;
        }finally{
            Draw.blend(Blending.normal);
            Blending.normal.apply();
        }
    }

    /** 统计 shader 单独容错：失败时只退回固定 SHADE_BASE，不影响主模糊链。 */
    private static boolean ensureMetricShader(){
        if(metricShader != null) return true;
        if(metricShaderFailed) return false;
        try{
            metricShader = new Shader(QUAD_VERT, METRIC_FRAG);
            return true;
        }catch(Throwable t){
            metricShaderFailed = true;
            Log.err("TMail blur metric shader failed: " + t);
            return false;
        }
    }

    private static boolean ensureShaders(){
        if(shaderFailed) return false;
        if(blurShader != null && downsampleShader != null && compositeShader != null) return true;
        try{
            if(downsampleShader == null) downsampleShader = new Shader(QUAD_VERT, DOWNSAMPLE_FRAG);
            if(blurShader == null) blurShader = new Shader(QUAD_VERT, BLUR_FRAG);
            if(compositeShader == null) compositeShader = new Shader(QUAD_VERT, COMPOSITE_FRAG);
            return true;
        }catch(Throwable t){
            disposeShaders();
            shaderFailed = true;
            Log.err("TMail blur shader failed: " + t);
            return false;
        }
    }

    private static void disposeShaders(){
        if(blurShader != null){
            blurShader.dispose();
            blurShader = null;
        }
        if(downsampleShader != null){
            downsampleShader.dispose();
            downsampleShader = null;
        }
        if(compositeShader != null){
            compositeShader.dispose();
            compositeShader = null;
        }
        if(metricShader != null){
            metricShader.dispose();
            metricShader = null;
        }
    }

    /** 模组卸载时释放静态 shader；FBO 由各实例 remove() 释放。 */
    public static void dispose(){
        disposeShaders();
        shaderFailed = false;
        metricShaderFailed = false;
    }
}
