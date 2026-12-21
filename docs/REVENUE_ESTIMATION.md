# Limitaciones de la estimación de ingresos

> [!IMPORTANT]
> Todas las cifras de ingresos mostradas por RoDevTools son **estimaciones heurísticas simplificadas** derivadas únicamente del número de jugadores concurrentes (CCU). **No son datos financieros reales ni oficiales de Roblox** y no deben usarse para decisiones contables, de inversión o de negocio.

---

## Fórmulas actuales en el código

### 1. Ingreso mensual estimado (`GameService.calculateMonthlyRevenue`)

Ubicación: `backend/src/main/java/com/rodevtools/backend/service/GameService.java` (líneas 80-82):

```java
public double calculateMonthlyRevenue(Long playing) {
    return playing != null ? playing * 4.5 * 30 : 0.0;
}
```

Equivale a:

$$\text{monthlyRevenue} = \text{playing} \times 135.0\text{ USD/mes}$$

Dónde se utiliza:

- `GameService.toGameResponseDto()` (listados `/api/universes` y radar `/api/radar`).
- `GameService.getXRayDetails()` (campo `monthlyRevenue` de `XRayDetailsDto`).
- `GameService.getMarketSummary()` (`estimatedMarketMonthlyRevenueUsd = calculateMonthlyRevenue(totalActivePlayers)`).
- `GameController.getRisingStars()` (campo `monthlyRevenueEst` de `RisingStarResponseDto`).
- `UserRadarService.exportRadarToCsv()` (columna `estimatedMonthlyRevenueUsd`, vía `toGameResponseDto`).

### 2. Ingreso diario estimado (`GameService.getXRayDetails`)

Ubicación: `backend/src/main/java/com/rodevtools/backend/service/GameService.java` (líneas 125-126):

```java
long avgCcu = dayPoint.getAveragePlaying() != null ? dayPoint.getAveragePlaying() : 0L;
double dailyRevenue = avgCcu * 0.15;
```

Equivale a:

$$\text{dailyRevenue} = \text{avgCcu} \times 0.15\text{ USD/día}$$

Fuente de datos: `GameSnapshotRepository.getDailyAnalytics(universeId)`, que une `game_daily_analytics` (días ya consolidados) con promedios diarios calculados sobre `game_snapshots` (días posteriores aún sin consolidar). Este valor también se exporta como `estimatedDailyRevenueUsd` en `GameService.exportXRayToCsv()`.

---

## Discrepancia crítica (factor 30x) entre ingreso diario y mensual

> [!WARNING]
> Actualmente existe una **inconsistencia de un factor 30x** entre el cálculo diario y el cálculo mensual en `GameService.java`.

Si el ingreso diario se calcula como `avgCcu * 0.15`, el ingreso mensual implícito para un CCU constante durante 30 días sería:

$$\text{avgCcu} \times 0.15 \times 30 = \text{avgCcu} \times 4.5\text{ USD/mes}$$

Sin embargo, `calculateMonthlyRevenue(playing)` multiplica **`4.5 * 30 = 135.0`**, lo cual aplica el factor de 30 días dos veces (o equivale a asumir `$4.50 USD/día` por CCU en lugar de `$0.15 USD/día`).

**Ejemplo numérico con 1 000 CCU constantes:**

| Métrica | Fórmula en código | Resultado |
| :--- | :--- | ---: |
| Ingreso diario (`dailyMetrics[].revenue`) | `1000 * 0.15` | `$150 / día` |
| Suma de 30 días de `dailyMetrics[].revenue` | `30 * (1000 * 0.15)` | `$4,500 / mes` |
| Ingreso mensual (`monthlyRevenue`, `monthlyRevenueEst`, `estimatedMarketMonthlyRevenueUsd`) | `1000 * 4.5 * 30` | **`$135,000 / mes`** |

Además, el cálculo mensual usa el **CCU instantáneo** (`game.getPlaying()`), mientras que el cálculo diario usa el **CCU promedio del día** (`averagePlaying`).

---

## Datos simulados en comparativas de periodo (frontend)

En los gráficos de `Game X-Ray` y `Game Comparer`, la opción de comparar contra el periodo anterior (*"vs. Previous Week"*, *"vs. Previous Month"*, *"vs. Previous 3 Months"*) **no consulta datos reales de ese periodo previo**.

Ubicaciones:
- `frontend/src/app/xray/components/XRayChartsSection.tsx` (líneas 51-63)
- `frontend/src/app/compare/page.tsx` (líneas 185-197)

Ambas implementan la misma función determinista sintética:

```ts
const getComparisonData = (data: DailyMetric[], dataKey: "ccu" | "visits" | "revenue") => {
  if (!comparisonPeriod || !data.length) return data;

  return data.map((point, idx) => {
    const baseVal = Number(point[dataKey] || 0);
    const seed = (idx * 7 + comparisonPeriod) % 17;
    const variation = 0.82 + (seed / 17) * 0.18;
    return {
      ...point,
      [`${dataKey}_prev`]: Math.round(baseVal * variation),
    };
  });
};
```

Esto significa que la serie histórica "anterior" generada en el cliente **siempre oscila artificialmente entre el 82% y el ~99%** del valor actual, sin relación con el rendimiento real pasado del juego.

---

## Otras limitaciones del modelo

1. **Sin contexto de monetización real**: no considera Gamepasses, Developer Products, suscripciones, Engagement-Based Payouts (EBP), ingresos publicitarios, economía del género ni retención/ARPDAU.
2. **Sin segmentación geográfica ni de plataforma**: trata por igual a jugadores en distintos países y dispositivos (móvil, PC, consola), cuya monetización media varía ampliamente.
3. **Etiquetado ambiguo entre bruto y neto**: en `XRayMetricsGrid.tsx` se etiqueta como *"Estimated gross (USD)"*, mientras que en `rising/page.tsx` y `compare/page.tsx` aparece como *"Est. Monthly Rev"*. El código no distingue ni descuenta comisiones de Roblox ni retenciones DevEx en esas métricas.
4. **Sesgo de muestreo del scheduler**: `GameDataScheduler` sincroniza juegos cada hora únicamente cuando `last_synced_at` supera `cutoff-hours` (6 horas por defecto), por lo que picos y caídas intermedias de CCU no quedan reflejados. A partir de los 14 días (`SnapshotConsolidationService.DEFAULT_RETENTION_DAYS`), los snapshots crudos se consolidan en un promedio diario (`AVG(playing)`).
5. **Cálculo de visitas diarias (`GameService.getXRayDetails`)**: el primer punto de `dailyMetrics` siempre reporta `dailyVisits = 0` (por falta de día previo). Si existen huecos entre fechas registradas, el incremento acumulado de `max_visits` se divide linealmente por `daysGap`.
6. **Valores nulos o cero**: si `playing` es `null` o `0`, el ingreso estimado devuelto es `0.0`.

---

## Constantes de la calculadora DevEx y de impuestos (frontend)

La calculadora de `/devex` (`frontend/src/app/devex/page.tsx`) y el estimador rápido de `/` (`frontend/src/app/page.tsx`) operan de forma independiente del backend con constantes **hardcodeadas**:

| Constante / regla | Valor en código | Observación |
| :--- | :--- | :--- |
| `DEVEX_RATE` | `$0.0035 USD / R$` | Tasa fija; no se consulta dinámicamente a Roblox. |
| `MIN_ELIGIBLE_ROBUX` | `30,000 R$` | Umbral mínimo mostrado para elegibilidad DevEx. |
| `BUYING_RATE` | `$0.0125 USD / R$` | Usado solo para estimar el *spread* de la plataforma (~72%). |
| `TAX_RATE` | `30%` | Retención fija asumida; en la práctica varía según país y tratados fiscales. |
| Comisiones de retiro | PayPal: `2% (máx. $20)` · Wire: `$25` · Tipalti eCheck: `$1.50` · Physical Check: `$3.00` | Valores fijos que pueden cambiar según proveedor/país. |
| Impuesto de transferencia / marketplace | P2P: `30%` · Marketplace sin Premium: `30%` · Marketplace con Premium: `10%` | Redondeo con `Math.floor` / `Math.ceil` según modo *send* o *receive*. |

---

## Mejoras recomendadas a futuro

- **Corregir y unificar la fórmula mensual**: alinear `calculateMonthlyRevenue()` con la fórmula diaria (`playing * 0.15 * 30 = playing * 4.5`) o documentar y calibrar ambas contra benchmarks reales de Roblox.
- **Reemplazar comparativas sintéticas**: eliminar la variación artificial de `getComparisonData()` en `XRayChartsSection.tsx` y `compare/page.tsx`, reemplazándola por una consulta real del periodo anterior desde el backend (o mostrar aviso explícito / deshabilitarla si no hay histórico suficiente).
- **Aclarar etiquetas en la UI**: indicar explícitamente en el frontend que los ingresos son estimaciones heurísticas aproximadas y si representan valor bruto o neto.
- **Usar rangos o factores por categoría**: en lugar de un único número puntual basado en un multiplicador constante, estimar rangos mínimo–máximo o ponderar por tipo/categoría de juego cuando exista información suficiente.
