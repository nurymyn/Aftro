SELECT a.slug, a.name, a.width_m, a.length_m, a.height_m,
       COALESCE(
           jsonb_agg(jsonb_build_object(
               'slug', f.slug, 'name', f.name,
               'wall_finish', f.wall_finish, 'floor_finish', f.floor_finish
           ) ORDER BY f.slug) FILTER (WHERE f.slug IS NOT NULL),
           '[]'::jsonb
       ) AS finishes
FROM apartments AS a
LEFT JOIN finish_packages AS f ON f.apartment_slug = a.slug
WHERE a.slug = %s
GROUP BY a.slug;
