//! IPSable extensions to the sable_rapier natives (portal-physics spec phase 4),
//! rebased onto sable 2.0.3 (scene handles are raw `Arc<PhysicsScene>` pointers; sable
//! data lives behind `RwLock`, so hook-time reads are properly synchronized).
//!
//! Exposed under the `dev.dominiklol.brokenportals.impl.compat.sable.PortalRapierNatives` Java class (originally IPSable's `ipl.sable.natives.IplRapierNatives`) — sable's own JNI
//! surface is untouched.

use jni::JNIEnv;
use jni::objects::{JClass, JDoubleArray};
use jni::sys::{jboolean, jdouble, jint, jlong};
use std::collections::HashSet;
use marten::Real;
use rapier3d::dynamics::RigidBodyBuilder;
use rapier3d::geometry::{ColliderBuilder, SharedShape};
use rapier3d::glamx::{Pose3, Quat};
use rapier3d::math::Vec3;
use rapier3d::prelude::{ActiveHooks, RigidBodyHandle};

use crate::scene::{LevelColliderID, PhysicsScene};

#[unsafe(no_mangle)]
pub extern "system" fn Java_dev_dominiklol_brokenportals_impl_compat_sable_natives_PortalRapierNatives_createPortalRim<'local>(
    _env: JNIEnv<'local>,
    _class: JClass<'local>,
    scene_handle: jlong,
    hole_width: jdouble,
    hole_height: jdouble,
    width: jdouble,
    half_thickness: jdouble,
) -> jint {
    if scene_handle == 0 || hole_width <= 0.0 || hole_height <= 0.0 || width <= 0.0
        || half_thickness <= 0.0 {
        return -1;
    }
    let scene = unsafe { &*(scene_handle as *const PhysicsScene) };
    let width = width as Real;
    let half_thickness = half_thickness as Real;
    let hole_width = hole_width as Real;
    let hole_height = hole_height as Real;
    let half_w = hole_width * 0.5;
    let half_h = hole_height * 0.5;

    let bars = [
        (Vec3::new(-half_w - width * 0.5, 0.0, 0.0), width * 0.5, half_thickness, half_h + width),
        (Vec3::new(half_w + width * 0.5, 0.0, 0.0), width * 0.5, half_thickness, half_h + width),
        (Vec3::new(0.0, 0.0, -half_h - width * 0.5), half_w, half_thickness, width * 0.5),
        (Vec3::new(0.0, 0.0, half_h + width * 0.5), half_w, half_thickness, width * 0.5),
    ];

    let mut sim = scene.sim_data.write().unwrap_or_else(std::sync::PoisonError::into_inner);
    let body = sim.rigid_body_set.insert(RigidBodyBuilder::kinematic_position_based());
    let crate::scene::SimulationSceneData { collider_set, rigid_body_set, .. } = &mut *sim;
    for (position, x, y, z) in bars {
        let collider = ColliderBuilder::new(SharedShape::cuboid(x, y, z))
            .position(Pose3::from_translation(position))
            .friction(0.45)
            .active_hooks(ActiveHooks::MODIFY_SOLVER_CONTACTS)
            .collision_groups(crate::groups::level_group(scene.chart))
            .build();
        collider_set.insert_with_parent(collider, body, rigid_body_set);
    }

    let id = next_portal_rim_id();
    drop(sim);
    let mut rims = IPL_PORTAL_RIMS.write().unwrap_or_else(std::sync::PoisonError::into_inner);
    rims.insert((scene_handle, id), PortalRim {
        body, positioned: false,
    });
    id
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_dev_dominiklol_brokenportals_impl_compat_sable_natives_PortalRapierNatives_setPortalRimTransform<'local>(
    _env: JNIEnv<'local>,
    _class: JClass<'local>,
    scene_handle: jlong,
    rim_id: jint,
    x: jdouble, y: jdouble, z: jdouble,
    qx: jdouble, qy: jdouble, qz: jdouble, qw: jdouble,
) {
    let Some((body_handle, first_pose)) = IPL_PORTAL_RIMS.write().unwrap_or_else(std::sync::PoisonError::into_inner)
        .get_mut(&(scene_handle, rim_id))
        .map(|rim| {
            let first_pose = !rim.positioned;
            rim.positioned = true;
            (rim.body, first_pose)
        }) else {
        return;
    };
    if scene_handle == 0 { return; }
    let scene = unsafe { &*(scene_handle as *const PhysicsScene) };
    let mut sim = scene.sim_data.write().unwrap_or_else(std::sync::PoisonError::into_inner);
    if let Some(body) = sim.rigid_body_set.get_mut(body_handle) {
        let pose = Pose3 {
            translation: Vec3::new(x as Real, y as Real, z as Real),
            rotation: Quat::from_xyzw(qx as Real, qy as Real, qz as Real, qw as Real).normalize(),
        };

        if first_pose {
            body.set_position(pose, false);
        }
        body.set_next_kinematic_position(pose);
    }
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_dev_dominiklol_brokenportals_impl_compat_sable_natives_PortalRapierNatives_removePortalRim<'local>(
    _env: JNIEnv<'local>, _class: JClass<'local>, scene_handle: jlong, rim_id: jint,
) {
    let Some(rim) = IPL_PORTAL_RIMS.write().unwrap_or_else(std::sync::PoisonError::into_inner).remove(&(scene_handle, rim_id)) else {
        return;
    };
    if scene_handle == 0 { return; }
    let scene = unsafe { &*(scene_handle as *const PhysicsScene) };
    let mut sim = scene.sim_data.write().unwrap_or_else(std::sync::PoisonError::into_inner);

    let crate::scene::SimulationSceneData {
        rigid_body_set, island_manager, collider_set, impulse_joint_set,
        multibody_joint_set, ..
    } = &mut *sim;
    rigid_body_set.remove(rim.body, island_manager, collider_set,
        impulse_joint_set, multibody_joint_set, true);
}

static IPL_PORTAL_RIMS: std::sync::LazyLock<std::sync::RwLock<std::collections::HashMap<
    (jlong, jint), PortalRim
>>> = std::sync::LazyLock::new(|| std::sync::RwLock::new(std::collections::HashMap::new()));
static IPL_PORTAL_RIM_IDS: std::sync::atomic::AtomicI32 = std::sync::atomic::AtomicI32::new(-2);

struct PortalRim {
    body: RigidBodyHandle,
    positioned: bool,
}

fn next_portal_rim_id() -> jint {
    IPL_PORTAL_RIM_IDS.fetch_sub(1, std::sync::atomic::Ordering::Relaxed)
}

pub fn is_portal_rim_body(body: Option<RigidBodyHandle>) -> bool {
    let Some(body) = body else { return false; };
    let rims = IPL_PORTAL_RIMS.read().unwrap_or_else(std::sync::PoisonError::into_inner);
    !rims.is_empty() && rims.values().any(|rim| rim.body == body)
}

#[derive(Debug, Clone)]
pub struct IplClipRegion {
    pub point: Vec3,
    pub normal: Vec3,
    pub axis_w: Vec3,
    pub half_w: Real,
    pub axis_h: Vec3,
    pub half_h: Real,
    pub skin: Real,
    pub max_depth: Real,
}

#[inline]
fn ipl_clip_stride(len: usize) -> usize {
    if len != 0 && len % 16 == 0 { 16 } else { 14 }
}

impl IplClipRegion {
    #[inline]
    pub fn contains(&self, p: Vec3) -> bool {
        let rel = p - self.point;
        let depth = rel.dot(self.normal);
        depth >= -self.skin
            && depth <= self.max_depth
            && rel.dot(self.axis_w).abs() <= self.half_w
            && rel.dot(self.axis_h).abs() <= self.half_h
    }
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_dev_dominiklol_brokenportals_impl_compat_sable_natives_PortalRapierNatives_setClipRegions<'local>(
    env: JNIEnv<'local>,
    _class: JClass<'local>,
    scene_handle: jlong,
    body_id: jint,
    data: JDoubleArray<'local>,
) {
    if scene_handle == 0 {
        return;
    }
    let len = match env.get_array_length(&data) {
        Ok(l) => l as usize,
        Err(_) => return,
    };
    let mut values = vec![0.0f64; len];
    if len > 0 && env.get_double_array_region(&data, 0, &mut values).is_err() {
        return;
    }

    let scene = unsafe { &*(scene_handle as *const PhysicsScene) };
    let mut sable_data = scene.sable_data.write().unwrap_or_else(std::sync::PoisonError::into_inner);
    let Some(info) = sable_data
        .level_colliders
        .get_mut(&(body_id as LevelColliderID))
    else {
        return;
    };

    info.clip_regions.clear();
    for c in values.chunks_exact(ipl_clip_stride(values.len())) {
        info.clip_regions.push(IplClipRegion {
            point: Vec3::new(c[0] as Real, c[1] as Real, c[2] as Real),
            normal: Vec3::new(c[3] as Real, c[4] as Real, c[5] as Real),
            axis_w: Vec3::new(c[6] as Real, c[7] as Real, c[8] as Real),
            half_w: c[9] as Real,
            axis_h: Vec3::new(c[10] as Real, c[11] as Real, c[12] as Real),
            half_h: c[13] as Real,
            skin: if c.len() > 14 { c[14] as Real } else { 1.0e-3 },
            max_depth: if c.len() > 15 { c[15] as Real } else { Real::MAX },
        });
    }
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_dev_dominiklol_brokenportals_impl_compat_sable_natives_PortalRapierNatives_connectedSableBodyIds<'local>(
    env: JNIEnv<'local>,
    _class: JClass<'local>,
    scene_handle: jlong,
    body_id: jint,
    rigid_only: jboolean,
) -> jni::objects::JIntArray<'local> {
    if scene_handle == 0 || body_id < 0 {
        return env.new_int_array(0).unwrap();
    }
    let scene = unsafe { &*(scene_handle as *const PhysicsScene) };
    let sable_data = scene.sable_data.read().unwrap_or_else(std::sync::PoisonError::into_inner);
    let Some(start) = sable_data.rigid_bodies.get(&(body_id as LevelColliderID)).copied() else {
        return env.new_int_array(0).unwrap();
    };
    let sable_handles: HashSet<_> = sable_data.rigid_bodies.values().copied().collect();
    let sim = scene.sim_data.read().unwrap_or_else(std::sync::PoisonError::into_inner);
    let mut connected = HashSet::from([start]);
    loop {
        let mut changed = false;
        for (_, joint) in sim.impulse_joint_set.iter() {
            if joint.body1 == scene.world.ground_handle || joint.body2 == scene.world.ground_handle {
                continue;
            }
            if rigid_only != 0
                && (!sable_handles.contains(&joint.body1) || !sable_handles.contains(&joint.body2))
            {
                continue;
            }
            if connected.contains(&joint.body1) && connected.insert(joint.body2) {
                changed = true;
            }
            if connected.contains(&joint.body2) && connected.insert(joint.body1) {
                changed = true;
            }
        }
        if !changed {
            break;
        }
    }
    let mut ids: Vec<jint> = sable_data.rigid_bodies.iter()
        .filter_map(|(id, handle)| connected.contains(handle).then_some(*id as jint))
        .collect();
    ids.sort_unstable();
    let result = env.new_int_array(ids.len() as i32).unwrap();
    if !ids.is_empty() {
        env.set_int_array_region(&result, 0, &ids).unwrap();
    }
    result
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_dev_dominiklol_brokenportals_impl_compat_sable_natives_PortalRapierNatives_createImageCollider<'local>(
    _env: JNIEnv<'local>,
    _class: JClass<'local>,
    scene_handle: jlong,
    body_id: jint,
    dx: jdouble,
    dy: jdouble,
    dz: jdouble,
    qx: jdouble,
    qy: jdouble,
    qz: jdouble,
    qw: jdouble,
) -> jlong {
    use rapier3d::prelude::*;

    if scene_handle == 0 || body_id < 0 {
        return -1;
    }
    let scene = unsafe { &*(scene_handle as *const PhysicsScene) };
    let mut sable_data = scene.sable_data.write().unwrap_or_else(std::sync::PoisonError::into_inner);
    let mut sim_data = scene.sim_data.write().unwrap_or_else(std::sync::PoisonError::into_inner);
    let sim_data = &mut *sim_data;

    let Some(body_handle) = sable_data.rigid_bodies.get(&(body_id as LevelColliderID)).copied() else {
        return -1;
    };
    let Some(info) = sable_data.level_colliders.get_mut(&(body_id as LevelColliderID)) else {
        return -1;
    };

    let native = sim_data
        .collider_set
        .get(info.collider)
        .and_then(|c| c.shape().as_shape::<crate::collider::LevelCollider>())
        .copied();
    let Some(native_shape) = native else {
        return -1;
    };
    let image_shape = crate::collider::LevelCollider {
        chart: scene.chart,
        ..native_shape
    };

    let prefix = rapier3d::math::Pose {
        translation: Vec3::new(dx as Real, dy as Real, dz as Real),
        rotation: rapier3d::math::Rotation::from_xyzw(
            qx as Real,
            qy as Real,
            qz as Real,
            qw as Real,
        )
            .normalize(),
    };
    let collider = ColliderBuilder::new(SharedShape::new(image_shape))
        .friction(0.525)
        .active_events(ActiveEvents::CONTACT_FORCE_EVENTS)
        .active_hooks(ActiveHooks::MODIFY_SOLVER_CONTACTS)
        .density(0.0)
        .collision_groups(crate::groups::image_group(scene.chart))
        .position(rapier3d::math::Pose::IDENTITY)
        .build();

    let handle =
        sim_data
            .collider_set
            .insert_with_parent(collider, body_handle, &mut sim_data.rigid_body_set);
    sim_data.collider_set.get_mut(handle).unwrap().set_portal_prefix(Some(prefix));
    let parent_pose = sim_data.rigid_body_set[body_handle].position().clone();
    sim_data.collider_set.get_mut(handle).unwrap()
        .refresh_portal_prefixed_pose(&parent_pose);

    info.image_colliders.push(handle);

    let (idx, generation) = handle.into_raw_parts();
    ((idx as jlong) << 32) | (generation as jlong)
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_dev_dominiklol_brokenportals_impl_compat_sable_natives_PortalRapierNatives_removeImageCollider<'local>(
    _env: JNIEnv<'local>,
    _class: JClass<'local>,
    scene_handle: jlong,
    body_id: jint,
    packed_handle: jlong,
) {
    use rapier3d::prelude::ColliderHandle;

    if scene_handle == 0 || packed_handle < 0 {
        return;
    }
    let scene = unsafe { &*(scene_handle as *const PhysicsScene) };
    let mut sable_data = scene.sable_data.write().unwrap_or_else(std::sync::PoisonError::into_inner);
    let mut sim_data = scene.sim_data.write().unwrap_or_else(std::sync::PoisonError::into_inner);
    let sim_data = &mut *sim_data;

    let handle = ColliderHandle::from_raw_parts(
        (packed_handle >> 32) as u32,
        (packed_handle & 0xFFFF_FFFF) as u32,
    );

    if let Some(info) = sable_data
        .level_colliders
        .get_mut(&(body_id as LevelColliderID))
    {
        info.image_colliders.retain(|h| *h != handle);
        info.image_clip.remove(&handle);
    }

    sim_data.collider_set.remove(
        handle,
        &mut sim_data.island_manager,
        &mut sim_data.rigid_body_set,
        true,
    );
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_dev_dominiklol_brokenportals_impl_compat_sable_natives_PortalRapierNatives_setImageClipRegions<'local>(
    env: JNIEnv<'local>,
    _class: JClass<'local>,
    scene_handle: jlong,
    body_id: jint,
    packed_handle: jlong,
    data: JDoubleArray<'local>,
) {
    use rapier3d::prelude::ColliderHandle;

    if scene_handle == 0 || packed_handle < 0 {
        return;
    }
    let len = match env.get_array_length(&data) {
        Ok(l) => l as usize,
        Err(_) => return,
    };
    let mut values = vec![0.0f64; len];
    if len > 0 && env.get_double_array_region(&data, 0, &mut values).is_err() {
        return;
    }

    let scene = unsafe { &*(scene_handle as *const PhysicsScene) };
    let mut sable_data = scene.sable_data.write().unwrap_or_else(std::sync::PoisonError::into_inner);
    let Some(info) = sable_data
        .level_colliders
        .get_mut(&(body_id as LevelColliderID))
    else {
        return;
    };

    let handle = ColliderHandle::from_raw_parts(
        (packed_handle >> 32) as u32,
        (packed_handle & 0xFFFF_FFFF) as u32,
    );
    let mut regions = Vec::with_capacity(values.len() / 14);
    for c in values.chunks_exact(ipl_clip_stride(values.len())) {
        regions.push(IplClipRegion {
            point: Vec3::new(c[0] as Real, c[1] as Real, c[2] as Real),
            normal: Vec3::new(c[3] as Real, c[4] as Real, c[5] as Real),
            axis_w: Vec3::new(c[6] as Real, c[7] as Real, c[8] as Real),
            half_w: c[9] as Real,
            axis_h: Vec3::new(c[10] as Real, c[11] as Real, c[12] as Real),
            half_h: c[13] as Real,
            skin: if c.len() > 14 { c[14] as Real } else { 1.0e-3 },
            max_depth: if c.len() > 15 { c[15] as Real } else { Real::MAX },
        });
    }
    if regions.is_empty() {
        info.image_clip.remove(&handle);
    } else {
        info.image_clip.insert(handle, regions);
    }
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_dev_dominiklol_brokenportals_impl_compat_sable_natives_PortalRapierNatives_callbackChart<'local>(
    _env: JNIEnv<'local>,
    _class: JClass<'local>,
) -> jint {
    crate::hooks::CALLBACK_CHART.with(|c| c.get())
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_dev_dominiklol_brokenportals_impl_compat_sable_natives_PortalRapierNatives_sceneChart<'local>(
    _env: JNIEnv<'local>,
    _class: JClass<'local>,
    scene_handle: jlong,
) -> jint {
    if scene_handle == 0 {
        return -1;
    }
    let scene = unsafe { &*(scene_handle as *const PhysicsScene) };
    scene.chart as jint
}
