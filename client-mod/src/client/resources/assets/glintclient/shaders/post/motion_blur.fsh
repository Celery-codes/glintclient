#version 330
#extension GL_ARB_separate_shader_objects : require

// Motion blur from the camera's own movement. For each pixel, work out where that
// point of the world was on screen last frame, and average the picture along the line
// between there and here. Nothing is kept from earlier frames, so nothing trails.
//
// InSampler is the frame so far, DepthSampler its depth, and BeforeSampler the depth to
// go by: the same again, or with a shader pack the depth as it was when only the terrain
// had been drawn. Reproject takes a point of this frame (clip space) to
// where it was last frame; ReprojectTurn is the same for the camera's turning alone,
// which moves every pixel the same way whatever its depth. Amount is: x the length of
// the smear as a share of the movement, y the most samples to take, z which part of
// the movement to smear (0 all of it, 1 what moving through the world adds, 2 the
// turning; plus 4 to take care, below), w a depth nearer than which pixels are left alone.

uniform sampler2D InSampler;
uniform sampler2D DepthSampler;
uniform sampler2D BeforeSampler;

layout(std140) uniform MotionBlur {
    mat4 Reproject;
    mat4 ReprojectTurn;
    vec4 Amount;
};

layout(location = 0) in vec2 texCoord;

// The longest smear, as a share of the screen: a teleport shouldn't wipe the picture.
const float LONGEST = 0.4;
// Depths this close together are the same surface.
const float SAME_DEPTH = 0.0000005;

// Whether the pixel at a place is one to leave alone: the hand (nearer than Amount.w),
// or something drawn over the terrain since BeforeSampler was taken.
bool leftAlone(vec2 place) {
    float depth = texture(DepthSampler, place).r;
    return depth > Amount.w || abs(texture(BeforeSampler, place).r - depth) > SAME_DEPTH;
}

// Where a point of this frame was on screen last frame.
vec2 before(mat4 reproject, vec3 point) {
    vec4 clip = reproject * vec4(point, 1.0);
    // Behind last frame's camera: there is no "where it was".
    return clip.w > 0.00001 ? clip.xy / clip.w * 0.5 + 0.5 : texCoord;
}

// A different value for every pixel, to move each one's samples apart: banding
// becomes fine grain (interleaved gradient noise).
float grain(vec2 pixel) {
    return fract(52.9829189 * fract(dot(pixel, vec2(0.06711056, 0.00583715))));
}

// Depth runs from 0, far away, to 1 at the camera. The nearest around a pixel, so the
// edge of something close moves with it instead of with what is behind it.
float nearestDepth(sampler2D depths, ivec2 pixel) {
    ivec2 last = textureSize(depths, 0) - 1;
    float depth = texelFetch(depths, pixel, 0).r;
    depth = max(depth, texelFetch(depths, min(pixel + ivec2(1, 0), last), 0).r);
    depth = max(depth, texelFetch(depths, max(pixel - ivec2(1, 0), ivec2(0)), 0).r);
    depth = max(depth, texelFetch(depths, min(pixel + ivec2(0, 1), last), 0).r);
    depth = max(depth, texelFetch(depths, max(pixel - ivec2(0, 1), ivec2(0)), 0).r);
    return depth;
}

// The pixel's color, smeared along the part of its movement since last frame that
// Amount asks for. `depth` is how far away the pixel's point of the world is.
vec4 smeared(float depth) {
    vec4 here = texture(InSampler, texCoord);
    vec3 point = vec3(texCoord * 2.0 - 1.0, depth);
    vec2 whole = texCoord - before(Reproject, point);
    vec2 turn = texCoord - before(ReprojectTurn, point);
    // The share of the movement that goes the way the turning does, up to as much as
    // the turning itself. The rest is what moving through the world added.
    float turned = dot(turn, turn);
    vec2 along = turned > 1.0e-12 ? turn * clamp(dot(whole, turn) / turned, 0.0, 1.0) : vec2(0.0);
    // Taking care: the frame already has in it things that are left alone, so their
    // colors are kept out of the smear of what is around them.
    bool careful = Amount.z > 3.5;
    float part = careful ? Amount.z - 4.0 : Amount.z;
    vec2 movement = part > 1.5 ? along : part > 0.5 ? whole - along : whole;

    float length2 = dot(movement, movement);
    if (length2 > LONGEST * LONGEST) {
        movement *= LONGEST * inversesqrt(length2);
    }
    vec2 size = vec2(textureSize(InSampler, 0));
    vec2 smear = movement * Amount.x;
    // Less than half a pixel: nothing to see.
    if (dot(smear * size, smear * size) < 0.25) {
        return here;
    }

    int most = max(int(Amount.y), 4);
    int samples = clamp(int(ceil(length(movement) * Amount.y)), 4, most);
    vec2 step = smear / float(samples);
    vec2 seed = gl_FragCoord.xy;
    vec3 sum = vec3(0.0);
    int taken = 0;
    for (int i = 0; i < samples; i++) {
        // Centered on the pixel: half the smear behind it, half ahead.
        float along_line = float(i) - float(samples) * 0.5 + grain(seed + vec2(float(i), float(i) * 1.4));
        vec2 place = texCoord + along_line * step;
        if (careful && leftAlone(place)) {
            continue;
        }
        vec3 color = texture(InSampler, place).rgb;
        // Squared, then rooted: closer to adding light than adding the stored colors,
        // so bright things stay bright in the smear.
        sum += color * color;
        taken++;
    }
    return taken > 0 ? vec4(sqrt(sum / float(taken)), 1.0) : here;
}

layout(location = 0) out vec4 fragColor;

void main() {
    ivec2 pixel = min(ivec2(gl_FragCoord.xy), textureSize(BeforeSampler, 0) - 1);
    float depth = texelFetch(DepthSampler, pixel, 0).r;
    // Nearer than Amount.w is the hand, where it is already in the picture. And where
    // the depth is no longer what it was with the terrain alone, something was drawn
    // over the terrain since (an entity, the hand). Both are left as they are.
    if (depth > Amount.w || abs(texelFetch(BeforeSampler, pixel, 0).r - depth) > SAME_DEPTH) {
        fragColor = texture(InSampler, texCoord);
        return;
    }
    fragColor = smeared(nearestDepth(BeforeSampler, pixel));
}
