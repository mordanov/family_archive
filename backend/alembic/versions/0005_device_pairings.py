"""device_pairings table; device_tokens.kind/requested_at/request_ip

Revision ID: 0005
Revises: 0004
Create Date: 2026-12-01
"""
from alembic import op
import sqlalchemy as sa
from sqlalchemy.dialects import postgresql

revision = "0005"
down_revision = "0004"
branch_labels = None
depends_on = None


def upgrade() -> None:
    op.create_table(
        "device_pairings",
        sa.Column("id", postgresql.UUID(as_uuid=True), primary_key=True),
        sa.Column("code", sa.String(6), nullable=False),
        sa.Column("poll_secret_hash", sa.String(64), nullable=False),
        sa.Column("device_name", sa.String(100), nullable=False),
        sa.Column("device_kind", sa.String(8), nullable=False),
        sa.Column("status", sa.String(16), nullable=False, server_default="pending"),
        sa.Column("confirmed_by", sa.BigInteger(), sa.ForeignKey("users.id", ondelete="SET NULL"), nullable=True),
        sa.Column("request_ip", sa.String(45), nullable=True),
        sa.Column("created_at", sa.DateTime(timezone=True), server_default=sa.func.now(), nullable=False),
        sa.Column("expires_at", sa.DateTime(timezone=True), nullable=False),
        sa.CheckConstraint("device_kind IN ('phone', 'tv')", name="ck_device_pairings_kind"),
        sa.CheckConstraint(
            "status IN ('pending', 'confirmed', 'consumed', 'expired')", name="ck_device_pairings_status"
        ),
    )
    op.create_index(
        "uq_device_pairings_code_pending",
        "device_pairings",
        ["code"],
        unique=True,
        postgresql_where=sa.text("status = 'pending'"),
    )
    op.create_index("ix_device_pairings_expires_at", "device_pairings", ["expires_at"])

    op.add_column("device_tokens", sa.Column("kind", sa.String(8), nullable=False, server_default="phone"))
    op.add_column(
        "device_tokens",
        sa.Column("requested_at", sa.DateTime(timezone=True), nullable=False, server_default=sa.func.now()),
    )
    op.add_column("device_tokens", sa.Column("request_ip", sa.String(45), nullable=True))
    op.execute("UPDATE device_tokens SET requested_at = created_at")
    op.create_check_constraint("ck_device_tokens_kind", "device_tokens", "kind IN ('phone', 'tv')")


def downgrade() -> None:
    op.drop_constraint("ck_device_tokens_kind", "device_tokens", type_="check")
    op.drop_column("device_tokens", "request_ip")
    op.drop_column("device_tokens", "requested_at")
    op.drop_column("device_tokens", "kind")
    op.drop_table("device_pairings")
