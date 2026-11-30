# 성능·장애 실험 결과

기술을 도입하거나 구조를 바꿀 때마다 Before/After 수치를 남긴다.
측정 방법과 원본 데이터를 함께 기록해 같은 조건으로 다시 잴 수 있게 한다.

| 번호 | 제목 | 관련 |
| --- | --- | --- |
| [001](001-kafka-outage-ticker-buffer.md) | Kafka 장애 시 시세 수신: 보관함 도입 전후 | #42, ADR 0020 |
| [002](002-multi-instance.md) | 다중 인스턴스: premium 공유 저장소·스케줄러 락·collector 리더 선출 | #61, #63, #65 |
| [003](003-snapshot-backfill.md) | 오래된 시세 스냅샷 제거와 공백 보정 | #75, #85, #87 |
| [004](004-storage-outage.md) | 저장소 장애 대응: Valkey·MariaDB 장애 주입 | #93, #97, #99, #103 |
