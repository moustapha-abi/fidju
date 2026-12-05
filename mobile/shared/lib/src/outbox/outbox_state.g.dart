// GENERATED CODE - DO NOT MODIFY BY HAND

part of 'outbox_state.dart';

// **************************************************************************
// RiverpodGenerator
// **************************************************************************

// GENERATED CODE - DO NOT MODIFY BY HAND
// ignore_for_file: type=lint, type=warning
/// État de la file locale pour l'interface (ADR 0014, point 4).

@ProviderFor(OutboxState)
const outboxStateProvider = OutboxStateProvider._();

/// État de la file locale pour l'interface (ADR 0014, point 4).
final class OutboxStateProvider
    extends $AsyncNotifierProvider<OutboxState, OutboxStatus> {
  /// État de la file locale pour l'interface (ADR 0014, point 4).
  const OutboxStateProvider._()
    : super(
        from: null,
        argument: null,
        retry: null,
        name: r'outboxStateProvider',
        isAutoDispose: true,
        dependencies: null,
        $allTransitiveDependencies: null,
      );

  @override
  String debugGetCreateSourceHash() => _$outboxStateHash();

  @$internal
  @override
  OutboxState create() => OutboxState();
}

String _$outboxStateHash() => r'a76f01919f1c0c1a9d63e480fc65ed4723111e50';

/// État de la file locale pour l'interface (ADR 0014, point 4).

abstract class _$OutboxState extends $AsyncNotifier<OutboxStatus> {
  FutureOr<OutboxStatus> build();
  @$mustCallSuper
  @override
  void runBuild() {
    final created = build();
    final ref = this.ref as $Ref<AsyncValue<OutboxStatus>, OutboxStatus>;
    final element =
        ref.element
            as $ClassProviderElement<
              AnyNotifier<AsyncValue<OutboxStatus>, OutboxStatus>,
              AsyncValue<OutboxStatus>,
              Object?,
              Object?
            >;
    element.handleValue(ref, created);
  }
}
