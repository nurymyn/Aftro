import ARKit
import simd

struct LiveRoomBounds {
  struct Wall {
    let start: SIMD2<Float>
    let end: SIMD2<Float>

    init?(_ plane: ARPlaneAnchor, floor: Float) {
      let world = plane.geometry.boundaryVertices.map {
        plane.transform * SIMD4<Float>($0.x, $0.y, $0.z, 1)
      }
      let normal = plane.transform.columns.1
      let axis = simd_normalize(SIMD2<Float>(normal.z, -normal.x))
      guard axis.x.isFinite, let bottom = world.map(\.y).min(), let top = world.map(\.y).max(),
        top > floor + 1.15, bottom < floor + 0.65 else { return nil }
      let points = world.map { SIMD2<Float>($0.x, $0.z) }
      guard let minPoint = points.min(by: { simd_dot($0, axis) < simd_dot($1, axis) }),
        let maxPoint = points.max(by: { simd_dot($0, axis) < simd_dot($1, axis) }),
        simd_distance(minPoint, maxPoint) >= 0.6 else { return nil }
      start = minPoint
      end = maxPoint
    }
  }

  let corner: SIMD2<Float>
  let along: SIMD2<Float>
  let across: SIMD2<Float>

  func contains(_ point: SIMD2<Float>, padding: Float) -> Bool {
    let offset = point - corner
    let width = simd_length(along), depth = simd_length(across)
    return (-padding...(width + padding)).contains(simd_dot(offset, along) / width)
      && (-padding...(depth + padding)).contains(simd_dot(offset, across) / depth)
  }

  init?(walls: [Wall], inside: SIMD2<Float>) {
    func sides(_ normal: SIMD2<Float>) -> [(Float, Wall)] {
      let tangent = SIMD2<Float>(-normal.y, normal.x)
      let center = simd_dot(inside, normal)
      let candidates = walls.compactMap { wall -> (Float, Wall)? in
        let span = wall.end - wall.start
        guard abs(simd_dot(span, tangent)) >= 0.985 * simd_length(span) else { return nil }
        return (simd_dot((wall.start + wall.end) / 2, normal), wall)
      }
      guard let near = candidates.filter({ $0.0 < center - 0.2 }).max(by: { $0.0 < $1.0 }),
        let far = candidates.filter({ $0.0 > center + 0.2 }).min(by: { $0.0 < $1.0 }),
        (0.8...20).contains(far.0 - near.0) else { return [] }
      return [near, far]
    }
    func supportsEdge(_ wall: Wall, _ start: SIMD2<Float>, _ end: SIMD2<Float>) -> Bool {
      let edge = end - start
      let length = simd_length(edge), axis = edge / length
      let a = simd_dot(wall.start - start, axis), b = simd_dot(wall.end - start, axis)
      let low = min(a, b), high = max(a, b)
      let overlap = min(length, high) - max(0, low)
      let missingAtEnd = min(1.35, max(0.6, length * 0.30))
      return overlap >= 0.55 * length && low <= missingAtEnd && high >= length - missingAtEnd
    }
    for reference in walls {
      let x = simd_normalize(reference.end - reference.start)
      let z = SIMD2<Float>(-x.y, x.x)
      let horizontal = sides(x), vertical = sides(z)
      guard horizontal.count == 2, vertical.count == 2 else { continue }
      let left = horizontal[0], right = horizontal[1], back = vertical[0], front = vertical[1]
      let a = x * left.0 + z * back.0
      let b = x * right.0 + z * back.0
      let c = x * right.0 + z * front.0
      let d = x * left.0 + z * front.0
      guard supportsEdge(back.1, a, b), supportsEdge(right.1, b, c), supportsEdge(front.1, c, d), supportsEdge(left.1, d, a)
        else { continue }
      let interior = walls.contains {
        let center = ($0.start + $0.end) / 2
        let u = simd_dot(center, x), v = simd_dot(center, z)
        return simd_distance($0.start, $0.end) > 1.1 && u > left.0 + 0.35 && u < right.0 - 0.35
          && v > back.0 + 0.35 && v < front.0 - 0.35
      }
      if interior { continue }
      corner = a
      along = b - a
      across = d - a
      return
    }
    return nil
  }
}
