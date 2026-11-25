WITH RECURSIVE split AS (
  SELECT SUBSTRING_INDEX(tags, ',', 1) AS tag,
         CASE WHEN LOCATE(',', tags) > 0 THEN SUBSTRING(tags, CHAR_LENGTH(SUBSTRING_INDEX(tags, ',', 1)) + 2) ELSE '' END AS rest
  FROM bgm_anime WHERE tags IS NOT NULL AND tags <> ''
  UNION ALL
  SELECT SUBSTRING_INDEX(rest, ',', 1),
         CASE WHEN LOCATE(',', rest) > 0 THEN SUBSTRING(rest, CHAR_LENGTH(SUBSTRING_INDEX(rest, ',', 1)) + 2) ELSE '' END
  FROM split WHERE rest <> ''
)
SELECT TRIM(tag) AS tag, COUNT(*) AS cnt
FROM split
WHERE TRIM(tag) <> ''
GROUP BY TRIM(tag)
ORDER BY cnt DESC, tag ASC
LIMIT 120;
