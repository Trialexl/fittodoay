import './widget.css';
import type { FeedItem, SocialWidget } from './types';

const shortDate = new Intl.DateTimeFormat('ru-RU', { day: 'numeric', month: 'short' });
const date = (value: string) => shortDate.format(new Date(value + 'T12:00:00'));
const number = (value: number) => value.toLocaleString('ru-RU');

function Comparison({
  day,
  data,
}: {
  day: string;
  data: NonNullable<SocialWidget['comparison']>;
}) {
  const max = Math.max(1, data.current_load, data.previous_load);
  return (
    <span className="sw-graph">
      <span className="sw-line">
        <b>{data.partial ? 'Нагрузка по общим упражнениям' : 'Нагрузка за тренировку'}</b>
        <b className="sw-delta">
          {data.delta_percent > 0 ? '+' : ''}
          {number(data.delta_percent)}%
        </b>
      </span>
      {[data.current_load, data.previous_load].map((load, i) => (
        <span className="sw-track" key={i}>
          <span>{date(i ? data.previous_date : day)}</span>
          <span>
            <i style={{ width: `${(100 * load) / max}%` }} />
          </span>
          <b>{number(load)}</b>
        </span>
      ))}
    </span>
  );
}

export function Widget({
  item,
  widget,
  compact,
}: {
  item: FeedItem;
  widget: SocialWidget;
  compact: boolean;
}) {
  const best = item.show_weights && item.record;
  const graph = item.show_weights && item.show_tonnage && widget.comparison;
  const hasPlan = widget.planned_sets != null && widget.planned_sets > 0;
  const complete = hasPlan && widget.completed_sets === widget.planned_sets;
  return (
    <span className="social-widget">
      <span className="sw-line">
        <span>
          <b className="sw-label">{item.program_name || 'Тренировка'}</b>
          <strong className="sw-title">
            {item.day_name || item.muscles.join(' · ') || 'Итоги тренировки'}
          </strong>
          <small>
            {!hasPlan
              ? 'Тренировка завершена'
              : complete
                ? 'План выполнен'
                : 'Выполнено частично'}
            {item.duration_minutes != null && ` · ${item.duration_minutes} мин`}
          </small>
        </span>
        <b
          className="sw-ring"
          style={{
            background: `conic-gradient(#53ecd1 ${item.completion_percent}%, #ffffff24 0)`,
          }}
        >
          <span>{item.completion_percent}%</span>
        </b>
      </span>
      <span className="sw-stats">
        <span>
          <b>{item.exercise_count}</b>
          <small>упражнений</small>
        </span>
        <span>
          <b>
            {widget.completed_sets}
            {hasPlan && ` / ${widget.planned_sets}`}
          </b>
          <small>подходов</small>
        </span>
        {item.show_tonnage && item.tonnage != null ? (
          <span>
            <b>{number(item.tonnage)}</b>
            <small>тоннаж, кг</small>
          </span>
        ) : (
          <span>
            <b>{number(widget.total_reps)}</b>
            <small>повторений</small>
          </span>
        )}
      </span>
      {graph ? (
        <Comparison day={item.date} data={graph} />
      ) : (
        <span className="sw-graph">
          {complete
            ? 'Все подходы выполнены по плану'
            : 'Нет данных для сравнения нагрузки'}
        </span>
      )}
      {best && (
        <span className="sw-line sw-record">
          <b>Личный рекорд</b>
          <span>
            {best.exercise_name} · {best.weight} кг
            {best.reps != null && ` × ${best.reps}`}
          </span>
        </span>
      )}
      {compact && (
        <span className="sw-line sw-link">
          Разбор по упражнениям<span aria-hidden>›</span>
        </span>
      )}
    </span>
  );
}

export function Breakdown({
  item,
  widget,
  own,
}: {
  item: FeedItem;
  widget: SocialWidget;
  own: boolean;
}) {
  const hasPrevious = widget.rows.some((row) => !!row.previous);
  return (
    <div className="social-widget sw-detail">
      <div className="sw-line">
        <strong>Подходы</strong>
        {hasPrevious && item.show_weights && item.show_tonnage && widget.comparison && (
          <small>Предыдущая: {date(widget.comparison.previous_date)}</small>
        )}
      </div>
      <small>В порядке тренировки{hasPrevious && ' · сейчас / ранее'}</small>
      <ol aria-label="Подходы">
        {widget.rows.map((row, index) => (
          <li key={index}>
            <div className="sw-line">
              <span className="sw-label">{String(index + 1).padStart(2, '0')}</span>
              <b className="flex-1">{row.name}</b>
              {row.badge && <b className="sw-progress">{row.badge}</b>}
            </div>
            <small>
              {row.current}
              {row.previous && ` / ${row.previous}`}
            </small>
          </li>
        ))}
      </ol>
      {own && widget.recommendations.length > 0 && (
        <div className="sw-note">
          <b className="sw-label">Следующий раз · только вам</b>
          {widget.recommendations.map((text, i) => (
            <p key={i}>{text}</p>
          ))}
        </div>
      )}
    </div>
  );
}
