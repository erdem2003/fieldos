import pytest

from app.modules.workorders.domain import (
    ALLOWED_TRANSITIONS,
    InvalidTransitionError,
    ensure_transition,
)
from app.modules.workorders.domain import (
    WorkOrderStatus as S,
)


def test_happy_path():
    path = [S.CREATED, S.ASSIGNED, S.ACCEPTED, S.ON_THE_WAY, S.IN_PROGRESS, S.PENDING_REVIEW, S.COMPLETED]
    for current, target in zip(path, path[1:], strict=False):
        ensure_transition(current, target)


@pytest.mark.parametrize(
    "current,target", [(S.CREATED, S.IN_PROGRESS), (S.ASSIGNED, S.COMPLETED), (S.COMPLETED, S.IN_PROGRESS)]
)
def test_invalid_transitions(current, target):
    with pytest.raises(InvalidTransitionError):
        ensure_transition(current, target)


def test_terminal_states():
    assert ALLOWED_TRANSITIONS[S.COMPLETED] == frozenset()
    assert ALLOWED_TRANSITIONS[S.CANCELLED] == frozenset()


def test_every_status_has_rules():
    assert set(ALLOWED_TRANSITIONS) == set(S)
